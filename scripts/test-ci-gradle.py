"""Offline checks for bounded Maven Central 429 retries; no Gradle or network is used."""
from __future__ import annotations
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
WRAPPER = ROOT / 'scripts/ci-gradle.sh'
ARGUMENTS = ['--no-daemon', '--console=plain', '-Pcoverage', 'test', 'jacocoTestReport', 'bootJar']
URL = 'https://repo.maven.apache.org/maven2/org/jacoco/org.jacoco.agent/0.8.15/org.jacoco.agent-0.8.15.pom'


def failure(url=URL, code=429, method='GET'):
    # Same default-console failure structure as Group2 run 47341359792.
    return ("FAILURE: Build failed with an exception.\n\n* What went wrong:\n"
        "Execution failed for task ':test'.\n"
        "> Could not resolve all files for configuration ':jacocoAgent'.\n"
        "   > Could not resolve org.jacoco:org.jacoco.agent:0.8.15.\n"
        f"      > Could not {method} '{url}'.\n"
        f"         > Received status code {code} from server: response\n"
        "\n* Try:\n> Run with --stacktrace option to get the stack trace.\nBUILD FAILED\n")


def verify(bash):
    fixture_root = ROOT / 'artifacts/verification'
    fixture_root.mkdir(parents=True, exist_ok=True)
    results = []
    cases = [
        ('success', [(0, 'BUILD SUCCESSFUL\n')], 0, []),
        ('central-429-then-success', [(31, failure()), (0, 'BUILD SUCCESSFUL\n')], 0, [30]),
        ('central-429-exhausted', [(11, failure()), (12, failure()), (23, failure())], 23, [30, 60]),
        ('test-assertion-failure', [(17, "DemoTest > assertion FAILED\n1 tests completed, 1 failed\n* What went wrong:\nExecution failed for task ':test'.\n> There were failing tests.\n")], 17, []),
        ('other-host-429', [(19, failure('https://example.org/maven2/org/jacoco/agent.pom'))], 19, []),
        ('spoofed-central-host', [(19, failure('https://repo.maven.apache.org.example.org/maven2/agent.pom'))], 19, []),
        ('central-500', [(20, failure(code=500))], 20, []),
        ('central-head-429', [(21, failure(method='HEAD')), (0, 'BUILD SUCCESSFUL\n')], 0, [30]),
        ('repo1-central-429', [(21, failure(URL.replace('repo.maven.apache.org', 'repo1.maven.org'))), (0, 'BUILD SUCCESSFUL\n')], 0, [30]),
        ('test-printed-central-error', [(22, '    ' + failure().replace('\n', '\n    ') + "\nDemoTest > assertion FAILED\n* What went wrong:\nExecution failed for task ':test'.\n> There were failing tests.\n")], 22, []),
        ('mixed-http-failures', [(24, failure().replace('\n* Try:', "\n> Could not GET 'https://example.org/dependency.pom'.\n> Received status code 429 from server: response\n* Try:"))], 24, []),
        ('dependency-verification-failure', [(25, failure().replace('\n* Try:', '\nDependency verification failed for configuration :testRuntimeClasspath\n* Try:'))], 25, []),
        ('compilation-failure', [(26, failure().replace('\n* Try:', '\nCompilation failed; see the compiler output.\n* Try:'))], 26, []),
        ('missing-artifact-and-429', [(27, failure().replace('\n* Try:', '\n> Could not find example:missing:1.0.\n* Try:'))], 27, []),
        ('passing-test-mentions-error', [(28, 'Passing test output: There were failing tests.\n' + failure()), (0, 'BUILD SUCCESSFUL\n')], 0, [30]),
        ('central-429-without-resolution-failure', [(29, f"Test output: Could not GET '{URL}'.\nReceived status code 429 from server: response\n")], 29, []),
        ('interrupted-build', [(130, failure())], 130, []),
    ]
    with tempfile.TemporaryDirectory(prefix='ci-gradle-mock-', dir=fixture_root) as temporary:
        base = Path(temporary).resolve()
        assert base.is_relative_to(fixture_root.resolve())
        for name, attempts, expected_status, expected_sleeps in cases:
            directory = base / name; directory.mkdir(); binary = directory / 'bin'; binary.mkdir()
            (directory / 'gradlew').write_text('#!/usr/bin/env bash\nset -eu\nn=0\nif [[ -f count ]]; then n=$(cat count); fi\nn=$((n+1))\nprintf "%s" "$n" > count\nprintf "%s\\n" "$@" > "args-$n"\nprintf "stdout attempt %s\\n" "$n"\nprintf "stderr attempt %s\\n" "$n" >&2\ncat "output-$n"\nexit "$(cat "status-$n")"\n', encoding='utf-8', newline='\n')
            (binary / 'sleep').write_text('#!/usr/bin/env bash\nprintf "%s\\n" "$1" >> sleeps\n', encoding='utf-8', newline='\n')
            for index, (status, output) in enumerate(attempts, 1):
                (directory / f'output-{index}').write_text(output, encoding='utf-8', newline='\n')
                (directory / f'status-{index}').write_text(str(status), encoding='ascii')
            subprocess.run([bash, '-c', 'chmod +x bin/sleep'], cwd=directory, check=True, capture_output=True)
            environment = os.environ.copy()
            # Normalize the mock PATH entry with Bash so Git for Windows does not split its drive colon.
            environment['MOCK_BIN'] = str(binary).replace('\\', '/')
            environment['MOCK_WRAPPER'] = str(WRAPPER).replace('\\', '/')
            command = [bash, '-c', 'export PATH="$(cd "$MOCK_BIN" && pwd):$PATH"; bash "$MOCK_WRAPPER" "$@"', 'mock-gradle'] + ARGUMENTS
            result = subprocess.run(command, cwd=directory, env=environment, capture_output=True, text=True, encoding='utf-8', timeout=15)
            actual_attempts = int((directory / 'count').read_text(encoding='ascii'))
            sleeps = [int(line) for line in (directory / 'sleeps').read_text(encoding='ascii').splitlines()] if (directory / 'sleeps').exists() else []
            assert result.returncode == expected_status, (name, result.returncode, result.stdout, result.stderr)
            assert actual_attempts == len(attempts), (name, actual_attempts)
            assert sleeps == expected_sleeps, (name, sleeps)
            for index, (_, output) in enumerate(attempts, 1):
                assert (directory / f'args-{index}').read_text(encoding='utf-8').splitlines() == ARGUMENTS
                assert f'stdout attempt {index}' in result.stdout and f'stderr attempt {index}' in result.stdout
                assert output in result.stdout
            results.append({'case': name, 'attempts': actual_attempts, 'backoffSeconds': sleeps,
                'exitCode': result.returncode, 'argumentsPreserved': True, 'allOutputPreserved': True,
                'stdout': result.stdout, 'stderr': result.stderr})
    return {'offline': True, 'cases': len(results), 'passed': len(results), 'results': results}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--bash', default=shutil.which('bash'))
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    if not args.bash: parser.error('Bash is required')
    report = verify(args.bash)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'offline': True, 'cases': report['cases'], 'passed': report['passed']}))
