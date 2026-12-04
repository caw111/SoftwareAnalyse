"""Build a deterministic standalone archive for an existing production gateway."""
import argparse
import gzip
import io
from pathlib import Path
import tarfile
import hashlib
import tempfile

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / 'frontend/web'
PUBLIC_ASSETS = {'.png', '.jpg', '.jpeg', '.webp', '.avif', '.svg', '.ico', '.woff', '.woff2'}


def package(output):
    sources = {name: ROOT / 'deploy/server' / name for name in ['install-web.py', 'serve.conf']}
    for path in sorted(WEB.rglob('*')):
        relative = path.relative_to(WEB)
        if path.is_symlink() or not path.is_file() or any(p.startswith('.') for p in relative.parts):
            continue
        if ((len(relative.parts) == 1 and path.suffix in {'.html', '.css', '.js'})
                or (relative.parts[0] == 'assets' and path.suffix in PUBLIC_ASSETS)):
            sources['web/' + relative.as_posix()] = path
    if 'web/index.html' not in sources:
        raise ValueError('Missing frontend/web/index.html')
    output = output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(prefix='.web-', dir=output.parent, delete=False) as temp:
        staged = Path(temp.name)
    try:
        with staged.open('wb') as dest, gzip.GzipFile(filename='', fileobj=dest, mode='wb', mtime=0) as compressed:
            with tarfile.open(fileobj=compressed, mode='w') as archive:
                for name, source in sorted(sources.items()):
                    data = source.read_bytes()
                    info = tarfile.TarInfo(name)
                    info.size = len(data)
                    info.mode = 0o644
                    archive.addfile(info, io.BytesIO(data))
        staged.replace(output)
    finally:
        staged.unlink(missing_ok=True)
    print(f'{hashlib.sha256(output.read_bytes()).hexdigest()}  {output}')


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('output', type=Path, nargs='?', default=ROOT / 'artifacts/academic-web.tar.gz')
    package(cli.parse_args().output)
