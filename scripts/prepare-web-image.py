"""Prepare a small web layer only when the deployed JAR provides the tested backend."""
import argparse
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


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('base', type=Path)
    parser.add_argument('tested', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    if prepare(args.base, args.tested, args.output):
        print('Verified identical backend and prepared all tested web assets.')
    else:
        print('Release requires a full runtime image.')
