"""Sequential public-API regression for a newly initialized, isolated demo catalog.

Keeps date-unknown and institution-only award records in their full denominators.
This verifies mechanical field coverage and filter behavior, not source correctness.
"""
from __future__ import annotations
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import runpy
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1]
QUALITY = runpy.run_path(str(ROOT / 'scripts/audit-frozen-catalog-quality.py'))


def expected_type(index):
    return {5: 'PATENT', 6: 'PROJECT', 7: 'AWARD'}.get(index % 8, 'PAPER')


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def projection(detail):
    return detail | {'abstractLength': len(detail.get('abstractText') or ''),
        'detailsJson': detail['details'],
        'contributors': [person | {'namePresent': bool((person.get('name') or '').strip())} for person in detail['contributors']],
        'sources': [{'id': source['id'], 'name': source['sourceName'], 'key': source['sourceKey'],
            'url': source['sourceUrl'], 'checksum': source['checksum'], 'fetchedAt': source['fetchedAt']} for source in detail['sources']]}


def self_check():
    assert dict(Counter(expected_type(i) for i in range(64))) == {'PAPER': 40, 'PATENT': 8, 'PROJECT': 8, 'AWARD': 8}
    for count, projects, awards, units in [(64, 1, 0, 4), (10000, 66, 66, 625)]:
        assert sum(expected_type(i) == 'PROJECT' and i % 19 == 0 for i in range(count)) == projects
        assert sum(expected_type(i) == 'AWARD' and i % 19 == 0 for i in range(count)) == awards
        assert sum(expected_type(i) == 'AWARD' and i % 16 == 7 for i in range(count)) == units
    assert QUALITY['present'](0) and not QUALITY['present'](None)
    print('self-check: fixed type/date/unit denominators and zero/unknown passed', flush=True)


def verify(base, count, jar, database, out):
    if not out.is_relative_to(ROOT / 'artifacts/verification') or not out.name.startswith('demo-field-regression-'):
        raise ValueError('Use a new artifacts/verification/demo-field-regression-* evidence directory')
    if (out / 'verification.json').exists(): raise ValueError('Existing evidence is immutable; choose a new output directory')
    out.mkdir(parents=True, exist_ok=True)
    requests = []; query_evidence = []; details = []

    def get(path, expected_status=200, **parameters):
        url = f'{base.rstrip("/")}/api/{path}?{urlencode(parameters, doseq=True)}'
        try:
            with urlopen(url, timeout=60) as response: status, result = response.status, json.load(response)
        except HTTPError as error: status, result = error.code, json.load(error)
        requests.append({'path': path, 'parameters': parameters, 'status': status})
        if status != expected_status: raise AssertionError(f'HTTP {status} for {url}: {result}')
        return result

    first = get('works', dataset='demo', size=100)
    revision = first['revision']; rows = []
    assert first['total'] == count
    for page in range((count + 99) // 100):
        response = first if page == 0 else get('works', dataset='demo', revision=revision, page=page, size=100)
        assert response['revision'] == revision and response['total'] == count
        assert len(response['items']) == min(100, count - page * 100)
        rows.extend(response['items'])
    assert len(rows) == len({row['id'] for row in rows}) == count
    assert all(row['simulated'] is True for row in rows)
    expected_types = dict(Counter(expected_type(i) for i in range(count)))
    assert dict(Counter(row['type'] for row in rows)) == expected_types
    assert get('works', dataset='real', revision=revision, size=1)['total'] == 0
    stats = get('statistics', dataset='demo', revision=revision)
    assert stats['revision'] == revision and stats['metrics']['total'] == count
    assert {entry['type']: entry['count'] for entry in stats['types']} == expected_types
    expected_unknown = sum(i % 19 == 0 for i in range(count))
    assert sum(entry['count'] for entry in stats['years'] if entry['year'] is None) == expected_unknown

    def check_query(label, expected_ids, **parameters):
        response = get('works', dataset='demo', revision=revision, size=100, **parameters)
        assert response['revision'] == revision and response['total'] == len(expected_ids), (label, response['total'], len(expected_ids))
        actual_ids = {row['id'] for row in response['items']}
        assert len(actual_ids) == min(100, len(expected_ids)) and actual_ids.issubset(expected_ids), label
        result_stats = get('statistics', dataset='demo', revision=revision, **parameters)
        assert result_stats['revision'] == revision and result_stats['metrics']['total'] == len(expected_ids), label
        query_evidence.append({'label': label, 'parameters': parameters, 'expectedTotal': len(expected_ids),
            'actualTotal': response['total'], 'actualIds': [row['id'] for row in response['items']],
            'statisticsTotal': result_stats['metrics']['total'], 'revision': revision})
        return response

    selected = [row for row in rows if row['type'] in ('PROJECT', 'AWARD')]
    with (out / 'project-award-details.ndjson').open('w', encoding='utf-8') as stream:
        for index, row in enumerate(selected):
            detail = get('works/' + row['id'], revision=revision)
            assert detail['revision'] == revision and detail['id'] == row['id'] and detail['simulated'] is True
            assert detail['contentRevision'] == row['contentRevision']
            assert detail.get('dateValue') == row.get('dateValue') and detail.get('datePrecision') == row.get('datePrecision')
            projected = projection(detail); flags, _ = QUALITY['checks'](projected, 'demo')
            assert all(flags[key] for key in QUALITY['CORE'][detail['type']] if key not in ('businessDate', 'datePrecision')), (row['id'], flags)
            assert bool(detail.get('dateValue')) == bool(detail.get('datePrecision'))
            if detail.get('dateValue'): assert flags['businessDate'] and flags['datePrecision']
            if detail.get('year') is None: assert detail.get('dateValue') is None and detail.get('datePrecision') is None
            if detail['type'] == 'PROJECT': assert QUALITY['present'](detail['details'].get('projectCategory'))
            else:
                assert QUALITY['present'](detail['details'].get('awardName')) and QUALITY['present'](detail['details'].get('awardLevel'))
                if not detail['contributors']:
                    assert detail['details'].get('recipientType') == 'ORGANIZATION'
                    assert QUALITY['present'](detail['details'].get('completionUnitsRaw')) and detail['institutions']
                else: assert all(person['role'] == 'AWARDEE' for person in detail['contributors'])
            details.append(detail); stream.write(json.dumps(detail, ensure_ascii=False) + '\n')
            if (index + 1) % 250 == 0: print(f'fixed-version public details {index + 1}/{len(selected)}', flush=True)

    for kind in ('PROJECT', 'AWARD'):
        typed = [detail for detail in details if detail['type'] == kind]
        unknown = sum(detail.get('year') is None for detail in typed)
        assert unknown == sum(expected_type(i) == kind and i % 19 == 0 for i in range(count))
        check_query(kind + ' all', [detail['id'] for detail in typed], type=kind)
        check_query(kind + ' known-year range excludes unknown', [detail['id'] for detail in typed if detail.get('year') is not None], type=kind, **{'from': 1000, 'to': 2200})
        scoped_stats = get('statistics', dataset='demo', revision=revision, type=kind)
        assert sum(entry['count'] for entry in scoped_stats['years'] if entry['year'] is None) == unknown
    projects = [detail for detail in details if detail['type'] == 'PROJECT']
    awards = [detail for detail in details if detail['type'] == 'AWARD']
    first_project = max(projects, key=lambda detail: len(detail['identifier']))
    first_award = awards[0]; first_unit = next(detail for detail in awards if not detail['contributors'])
    check_query('project exact identifier', [first_project['id']], type='PROJECT', projectNumber=first_project['identifier'])
    lead = first_project['contributors'][0]['name']
    check_query('project lead', [detail['id'] for detail in projects if any(person['name'] == lead for person in detail['contributors'])], type='PROJECT', projectLead=lead)
    funder = first_project['details'].get('fundingAgency') or first_project['authority']
    check_query('project funder', [detail['id'] for detail in projects if funder in (detail['details'].get('fundingAgency') or detail['authority'])], type='PROJECT', funder=funder)
    award_name = first_award['details']['awardName']
    check_query('award name', [detail['id'] for detail in awards if award_name in detail['details']['awardName']], type='AWARD', awardName=award_name)
    unit_name = first_unit['details']['completionUnitsRaw'][0]
    unit_expected = [detail['id'] for detail in awards if detail['details'].get('recipientType') == 'ORGANIZATION' and unit_name in detail['details'].get('completionUnitsRaw', [])]
    response = check_query('institution award object without personal recipients', unit_expected, type='AWARD', awardObject=unit_name)
    assert all(not row['contributors'] for row in response['items'])
    invalid = get('works', expected_status=400, dataset='demo', revision=revision, type='PROJECT', awardName=award_name)
    query_evidence.append({'label': 'incompatible field returns 400', 'status': 400, 'body': invalid})

    projected = [projection(detail) for detail in details]
    summary = QUALITY['summarize'](projected, 'demo')
    # The public detail API does not expose raw-source lengths; no raw-evidence completeness claim is made.
    for table in summary['byType'].values(): table['additionalCoverage'].pop('sourceEvidenceFields')
    report = {'basis': 'New isolated Bootstrap fixture; sequential public GETs only; no performance or human-correctness claim',
        'api': base, 'database': str(database), 'expectedCount': count, 'revision': revision,
        'jar': str(jar), 'jarSha256': sha(jar), 'scriptSha256': sha(Path(__file__)),
        'qualityScriptSha256': sha(ROOT / 'scripts/audit-frozen-catalog-quality.py'),
        'catalog': {'records': len(rows), 'real': 0, 'types': expected_types, 'unknownBusinessDate': expected_unknown,
            'sortedIdsSha256': hashlib.sha256('\n'.join(sorted(row['id'] for row in rows)).encode()).hexdigest()},
        'projectAwardSummary': summary, 'profileFields': {kind: QUALITY['CORE'][kind] for kind in ('PROJECT', 'AWARD')},
        'institutionOnlyAwards': sum(not detail['contributors'] for detail in awards),
        'namedPersonAwards': sum(bool(detail['contributors']) for detail in awards),
        'demonstrationValues': {'projectCategory': dict(Counter(detail['details']['projectCategory'] for detail in projects)),
            'awardName': dict(Counter(detail['details']['awardName'] for detail in awards)),
            'awardLevel': dict(Counter(detail['details']['awardLevel'] for detail in awards)),
            'awardRecipientType': dict(Counter(detail['details'].get('recipientType') for detail in awards))},
        'requests': {'total': len(requests), 'statuses': dict(Counter(item['status'] for item in requests)), 'execution': 'serial'},
        'files': {'project-award-details.ndjson': sha(out / 'project-award-details.ndjson')}}
    for name, data in [('verification.json', report), ('query-results.json', query_evidence), ('request-log.json', requests)]:
        (out / name).write_text(json.dumps(data, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'revision': revision, 'count': count, 'types': expected_types, 'requests': len(requests), 'output': str(out)}, ensure_ascii=True), flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--api')
    parser.add_argument('--expected-count', type=int, choices=(64, 10000))
    parser.add_argument('--jar', type=Path)
    parser.add_argument('--database', type=Path)
    parser.add_argument('--out', type=Path)
    parser.add_argument('--self-test', action='store_true')
    args = parser.parse_args(); self_check()
    if not args.self_test:
        if any(value is None for value in (args.api, args.expected_count, args.jar, args.database, args.out)):
            parser.error('--api, --expected-count, --jar, --database and --out are required')
        verify(args.api, args.expected_count, args.jar.resolve(), args.database.resolve(), args.out.resolve())
