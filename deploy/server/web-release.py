#!/usr/bin/python3
"""Activate the static portion of the tested archive under the deployment lock."""
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile


def unpack(archive, stage):
    # Neither the installer nor the nginx configuration in the bundle is executable input.
    remaining = 32 * 1024 * 1024
    with tarfile.open(archive, 'r:gz') as package:
        for index, entry in enumerate(package):
            remaining -= entry.size
            if index >= 1024 or remaining < 0 or not entry.isfile():
                raise ValueError('Invalid or oversized web archive')
            if entry.name in ('serve.conf', 'install-web.py'):
                continue
            name = PurePosixPath(entry.name)
            parts = name.parts
            if (len(parts) < 2 or parts[0] != 'web' or str(name) != entry.name
                    or '\\' in entry.name or any(p.startswith('.') for p in parts)):
                raise ValueError('Invalid asset path')
            if not ((len(parts) == 2 and name.suffix in {'.html', '.css', '.js'})
                    or (parts[1] == 'assets' and name.suffix in
                        {'.png', '.jpg', '.jpeg', '.webp', '.avif', '.svg', '.ico', '.woff', '.woff2'})):
                raise ValueError('Unsupported web asset')
            target = stage / 'api' / name
            target.parent.mkdir(parents=True, exist_ok=True)
            with target.open('xb') as output, package.extractfile(entry) as source:
                shutil.copyfileobj(source, output)
    home = (stage / 'api/web/index.html').read_bytes()
    if not home:
        raise ValueError('Missing web entry point')
    for path in [stage, *stage.rglob('*')]:
        path.chmod(0o755 if path.is_dir() else 0o644)
    return home


def activate(root, archive):
    public = root / 'web/public'
    live = public / '.live'
    previous = os.readlink(live) if live.is_symlink() else None
    if previous and not re.fullmatch(r'\.release-[a-z0-9_]+', previous):
        raise ValueError('Unrecognized previous web release')
    stage = Path(tempfile.mkdtemp(prefix='.release-', dir=public))
    link = public / (stage.name + '.next')
    try:
        home = unpack(archive, stage)
        link.symlink_to(stage.name)
        link.replace(live)
        try:
            actual = subprocess.check_output([
                'curl', '--fail', '--silent', '--show-error', '--max-time', '10',
                '--noproxy', '*', '--cacert', str(root / 'tls/server-ca.pem'),
                '--connect-to', '1.94.41.142:8080:127.0.0.1:8080',
                'https://1.94.41.142:8080/api/web/index.html'])
            if actual != home:
                raise RuntimeError('TLS gateway returned a different web release')
        except BaseException:
            if previous:
                link.symlink_to(previous)
                link.replace(live)
            else:
                live.unlink()
            raise
    finally:
        link.unlink(missing_ok=True)
        if not live.is_symlink() or os.readlink(live) != stage.name:
            shutil.rmtree(stage)
    if previous:
        shutil.rmtree(public / previous, ignore_errors=True)


if __name__ == '__main__':
    activate(Path.cwd(), Path(sys.argv[1]))
