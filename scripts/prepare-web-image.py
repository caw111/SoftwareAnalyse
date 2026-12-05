"""Stage a small release layer on the production image when its JAR can be reused."""
import argparse
import hashlib
from pathlib import Path, PurePosixPath
from zipfile import ZipFile


WEB = 'BOOT-INF/classes/static/api/web/'


def entries(jar):
    names = jar.namelist()
    if len(names) != len(set(names)):
        raise ValueError(f'Duplicate JAR entries in {jar.filename}')
    return set(names)


def prepare(base, tested, output):
    if output.exists():
        raise ValueError('The web layer staging directory must be new')
    with ZipFile(base) as old, ZipFile(tested) as new:
        previous, release = entries(old), entries(new)
        backend = {name for name in release if not name.startswith(WEB)}
        if backend != {name for name in previous if not name.startswith(WEB)}:
            return False
        # A missing web asset would still be accessible from the classpath fallback.
        if previous - release:
            return False
        if any(old.read(name) != new.read(name) for name in backend):
            return False
        web_files = sorted(name for name in release if name.startswith(WEB) and not name.endswith('/'))
        if WEB + 'index.html' not in web_files:
            raise ValueError('Web client missing from tested JAR')
        output.mkdir()
        for name in web_files:
            relative = name[len(WEB):]
            path = PurePosixPath(relative)
            if path.as_posix() != relative or path.is_absolute() or '..' in path.parts or '\\' in relative:
                raise ValueError(f'Invalid web asset path: {name}')
            target = output.joinpath(*path.parts)
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(new.read(name))
        return True


def dependency_range(path):
    """Byte range occupied by the consecutive nested dependencies in this boot JAR."""
    with ZipFile(path) as jar:
        start = None
        for item in sorted(jar.infolist(), key=lambda entry: entry.header_offset):
            if item.filename.startswith('BOOT-INF/lib/') and not item.is_dir():
                if start is None:
                    start = item.header_offset
            elif start is not None:
                return start, item.header_offset
        return (start, jar.start_dir) if start is not None else (0, 0)


def prepare_jar_delta(base, tested, output):
    # Production has 64 MiB of tmpfs. Reserve at least 24 MiB for other application I/O.
    size = tested.stat().st_size
    if size > 40 * 1024 ** 2:
        return False
    old_start, old_end = dependency_range(base)
    start, end = dependency_range(tested)
    length = end - start
    if not length or length < size // 2 or length != old_end - old_start:
        return False
    release = tested.read_bytes()
    with base.open('rb') as prior:
        prior.seek(old_start)
        if prior.read(length) != release[start:end]:
            return False
    output.mkdir()
    (output / 'prefix').write_bytes(release[:start])
    (output / 'suffix').write_bytes(release[end:])
    # tail -c +N uses a one-based byte position.
    (output / 'range').write_text(f'{old_start + 1} {length}\n', encoding='ascii')
    (output / 'app.jar.sha256').write_text(f'{hashlib.sha256(release).hexdigest()}  app.jar\n', encoding='ascii')
    return True


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('base', type=Path)
    parser.add_argument('tested', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    if prepare(args.base, args.tested, args.output):
        print('Verified identical backend and prepared all tested web assets.')
    elif prepare_jar_delta(args.base, args.tested, args.output.parent / 'jar-delta'):
        print('Reusing identical packaged dependencies to reconstruct the exact tested JAR.')
    else:
        print('Release requires a full runtime image.')
