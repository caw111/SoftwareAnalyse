"""Install a packaged web client on the existing Academic Platform gateway."""
import fcntl
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import tempfile


def replace_once(text, old, new):
    if text.count(new) == 1 and old not in text.replace(new, '', 1):
        return text
    if text.count(old) != 1 or new in text:
        raise ValueError('Unrecognized gateway configuration; review the installed file before updating.')
    return text.replace(old, new, 1)


def install(root, bundle):
    compose_file = root / 'compose.yml'
    nginx_file = root / 'nginx.conf'
    compose = ['docker', 'compose', '--project-directory', str(root),
               '--env-file', str(root / 'secrets.env'), '--env-file', str(root / 'release.env'),
               '-f', str(compose_file)]
    start = compose + ['up', '-d', '--no-deps', '--no-build', '--pull', 'never',
                       '--force-recreate', '--wait', '--wait-timeout', '60', 'gateway']
    probe = ['curl', '--fail', '--silent', '--show-error', '--max-time', '10', '--noproxy', '*',
             '--cacert', str(root / 'tls/server-ca.pem'),
             '--connect-to', '1.94.41.142:8080:127.0.0.1:8080']
    origin = 'https://1.94.41.142:8080'
    mount = '      - ./nginx.conf:/etc/nginx/nginx.conf:ro\n'
    prior_compose = compose_file.read_text()
    prefix, header, gateway = prior_compose.partition('\n  gateway:\n')
    if not header:
        raise ValueError('Could not locate the installed gateway service.')
    next_compose = prefix + header + replace_once(gateway, mount, mount + '      - ./web:/srv/academic-web:ro\n')
    prior_nginx = nginx_file.read_text()
    next_nginx = replace_once(prior_nginx, 'location / { return 404; }',
                              'include /srv/academic-web/serve.conf;')
    site = root / 'web'
    if site.is_symlink() or (site.exists() and
            (not site.is_dir() or next_compose != prior_compose or
             {entry.name for entry in site.iterdir()} != {'public', 'serve.conf'})):
        raise ValueError('Existing web directory does not match the installed gateway layout.')
    home = (bundle / 'web/index.html').read_bytes()
    if not home:
        raise ValueError('Web package has an empty index.html.')
    subprocess.run(probe + ['-o', '/dev/null', origin + '/api/reference'], check=True)

    with tempfile.TemporaryDirectory(prefix='.gateway-', dir=root, ignore_cleanup_errors=False) as tmp:
        stage = Path(tmp)
        new_site = stage / 'new-site'
        new_site.mkdir(mode=0o755)
        shutil.copytree(bundle / 'web', new_site / 'public')
        shutil.copyfile(bundle / 'serve.conf', new_site / 'serve.conf')
        # The container runs as uid 101, even if the operator used umask 077 to unpack the tarball.
        for path in [new_site, *new_site.rglob('*')]:
            path.chmod(0o755 if path.is_dir() else 0o644)
        for config, body in [(compose_file, next_compose), (nginx_file, next_nginx)]:
            shutil.copy2(config, stage / (config.name + '.old'))
            staged = stage / config.name
            staged.write_text(body)
            shutil.copymode(config, staged)
        previous_site = stage / 'old-site'
        restarted = False
        try:
            if site.exists():
                site.rename(previous_site)
            new_site.rename(site)
            (stage / compose_file.name).replace(compose_file)
            (stage / nginx_file.name).replace(nginx_file)
            subprocess.run(compose + ['config', '--quiet'], check=True)
            subprocess.run(compose + ['run', '--rm', '--no-deps', '--pull', 'never',
                                      '-T', 'gateway', '-t'], check=True)
            restarted = True
            subprocess.run(start, check=True)
            actual = subprocess.check_output(probe + ['--location', '--max-redirs', '2', '--proto-redir', '=https',
                                                      '--retry', '4', '--retry-connrefused', origin + '/'])
            if actual != home:
                raise RuntimeError('Published home page does not match this release.')
            subprocess.run(probe + ['-o', '/dev/null', origin + '/api/reference'], check=True)
        except BaseException:
            if not new_site.exists() and site.exists():
                site.rename(new_site)
            if previous_site.exists():
                previous_site.rename(site)
            for config in (compose_file, nginx_file):
                (stage / (config.name + '.old')).replace(config)
            if restarted:
                subprocess.run(start, check=True)
                subprocess.run(probe + ['-o', '/dev/null', origin + '/api/reference'], check=True)
            raise
    print('Web deployment verified: home page and API passed via the TLS gateway.')


if __name__ == '__main__':
    if os.geteuid() != 0:
        sys.exit('Run from the server administrator terminal.')
    root = Path('/opt/academic-platform')
    def interrupt(signum, frame):
        raise InterruptedError('Installer interrupted')
    signal.signal(signal.SIGTERM, interrupt)
    signal.signal(signal.SIGHUP, interrupt)
    with (root / 'deploy.lock').open('a') as lock:
        try:
            fcntl.flock(lock.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            sys.exit('Another deployment is active.')
        install(root, Path(__file__).resolve().parent)
