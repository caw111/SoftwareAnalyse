"""Check the offline installer, gateway rollback and the web files in the release JAR."""
import argparse
from contextlib import redirect_stdout
from html.parser import HTMLParser
import importlib.util
import io
import os
from pathlib import Path
import posixpath
import re
import shutil
import subprocess
import tarfile
import tempfile
import unittest
from unittest.mock import patch
from urllib.parse import urlsplit
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / 'deploy/server'


def load_module(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


installer = load_module('installer', SERVER / 'install-web.py')
packager = load_module('packager', ROOT / 'scripts/package-web.py')
web_image = load_module('web_image', ROOT / 'scripts/prepare-web-image.py')


class WebRuntimeLayer(unittest.TestCase):
    def test_changed_application_uses_exact_tested_jar_and_rejects_wrong_baseline(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            base, tested, delta = root / 'app.jar', root / 'new.jar', root / 'jar-delta'
            dependency = bytes(range(256)) * 32
            def write(path, app, dep):
                with ZipFile(path, 'w') as jar:
                    jar.writestr('BOOT-INF/classes/App.class', app)
                    jar.writestr('BOOT-INF/lib/example.jar', dep)
                    jar.writestr('BOOT-INF/layers.idx', 'index')
            write(base, b'original', dependency)
            write(tested, b'new release classes', dependency)
            self.assertTrue(web_image.prepare_jar_delta(base, tested, delta))
            script = delta / 'start-cached-jar.sh'
            shutil.copyfile(ROOT / 'backend' / script.name, script)
            stub = root / 'java'
            stub.write_text('#!/bin/sh\n[ "$1" = "-jar" ] && [ "$3" = "--test" ] && cmp "$2" "$TESTED"\n')
            stub.chmod(0o755)
            env = dict(os.environ, PATH=str(root) + ':' + os.environ['PATH'], TMPDIR=str(root), TESTED=str(tested))
            run = ['sh', str(script), '--test']
            subprocess.run(run, env=env, check=True, capture_output=True)
            write(base, b'original', b'x' * len(dependency))
            self.assertFalse(web_image.prepare_jar_delta(base, tested, root / 'other-delta'))
            self.assertNotEqual(subprocess.run(run, env=env, capture_output=True).returncode, 0)

    def test_only_equivalent_backend_and_complete_web_layer_can_reuse_runtime(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            index = web_image.WEB + 'index.html'
            entries = {'BOOT-INF/classes/Foo.class': b'app', 'BOOT-INF/lib/x.jar': b'dep', index: b'old'}
            def write(name, files):
                path = root / name
                with ZipFile(path, 'w') as jar:
                    for key, value in files.items():
                        jar.writestr(key, value)
                return path
            base = write('base.jar', entries)
            for replaced in [
                {**entries, 'BOOT-INF/classes/Foo.class': b'changed'},
                {**entries, 'BOOT-INF/lib/add.jar': b'new'},
                {k: v for k, v in entries.items() if k != 'BOOT-INF/lib/x.jar'},
                {k: v for k, v in entries.items() if k != index},
            ]:
                self.assertFalse(web_image.prepare(base, write('new.jar', replaced), root / 'web'))
                self.assertFalse((root / 'web').exists())
            tested = write('new.jar', {**entries, index: b'new', web_image.WEB + 'crawl.js': b'code'})
            self.assertTrue(web_image.prepare(base, tested, root / 'web'))
            self.assertEqual((root / 'web/index.html').read_bytes(), b'new')
            self.assertEqual((root / 'web/crawl.js').read_bytes(), b'code')


class WebInstallation(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.bundle = Path(temp.name) / 'bundle'
        self.root = Path(temp.name) / 'server'
        self.root.mkdir()
        (self.bundle / 'web').mkdir(parents=True)
        (self.bundle / 'web/index.html').write_text('new page')
        shutil.copyfile(SERVER / 'serve.conf', self.bundle / 'serve.conf')
        self.compose = (SERVER / 'compose.yml').read_text().replace('      - ./web:/srv/academic-web:ro\n', '') + '# local settings\n'
        self.nginx = (SERVER / 'nginx.conf').read_text().replace('include /srv/academic-web/serve.conf;', 'location / { return 404; }')
        (self.root / 'compose.yml').write_text(self.compose)
        (self.root / 'nginx.conf').write_text(self.nginx)
        (self.root / 'release.env').write_text('API_IMAGE=sha256:' + 'a' * 64)
        self.calls = []
        self.nginx_error = False
        self.stale_page = False

    def run_command(self, args, **kwargs):
        self.calls.append(args)
        if args[0] == 'curl':
            self.assertIn('--cacert', args)
            self.assertNotIn('--insecure', args)
            self.assertIn('1.94.41.142:8080:127.0.0.1:8080', args)
            self.assertTrue(args[-1].startswith('https://1.94.41.142:8080/'))
            if args[-1].endswith('/'):
                return b'old page' if self.stale_page else (self.root / 'web/public/index.html').read_bytes()
            return b'{}'
        cmd = args[args.index('-f') + 2:]
        if cmd == ['config', '--quiet']:
            return
        self.assertIn('--no-deps', cmd)
        self.assertEqual(cmd[cmd.index('--pull') + 1], 'never')
        if cmd[0] == 'run':
            self.assertEqual(cmd[-2:], ['gateway', '-t'])
            if self.nginx_error:
                raise subprocess.CalledProcessError(1, args)
        else:
            self.assertEqual((cmd[0], cmd[-1]), ('up', 'gateway'))

    def run_installer(self):
        with patch.object(subprocess, 'run', self.run_command), patch.object(subprocess, 'check_output', self.run_command):
            with redirect_stdout(io.StringIO()):
                installer.install(self.root, self.bundle)

    def test_first_install_and_update(self):
        self.run_installer()
        self.assertEqual((self.root / 'compose.yml').read_text(), (SERVER / 'compose.yml').read_text() + '# local settings\n')
        self.assertEqual((self.root / 'nginx.conf').read_text(), (SERVER / 'nginx.conf').read_text())
        (self.bundle / 'web/index.html').write_text('next release')
        self.run_installer()
        self.assertEqual((self.root / 'web/public/index.html').read_text(), 'next release')
        self.assertEqual((self.root / 'release.env').read_text(), 'API_IMAGE=sha256:' + 'a' * 64)
        self.assertEqual(sum('up' in call for call in self.calls), 2)

    def test_failed_syntax_check(self):
        self.nginx_error = True
        with self.assertRaises(subprocess.CalledProcessError):
            self.run_installer()
        self.assertFalse((self.root / 'web').exists())
        self.assertEqual((self.root / 'compose.yml').read_text(), self.compose)
        self.assertFalse(any('up' in call for call in self.calls))

    def test_failed_home_check_restores_prior_site(self):
        self.run_installer()
        (self.bundle / 'web/index.html').write_text('next release')
        self.stale_page = True
        with self.assertRaises(RuntimeError):
            self.run_installer()
        self.assertEqual((self.root / 'web/public/index.html').read_text(), 'new page')
        self.assertEqual(sum('up' in call for call in self.calls), 3)

    def test_local_gateway_customization_requires_review(self):
        (self.root / 'nginx.conf').write_text(self.nginx.replace('return 404;', 'return 401;'))
        with self.assertRaises(ValueError):
            self.run_installer()
        self.assertFalse(self.calls)
        self.assertEqual((self.root / 'compose.yml').read_text(), self.compose)

    def test_unrelated_web_directory_is_preserved(self):
        (self.root / 'web').mkdir()
        (self.root / 'web/other-site.html').write_text('local content')
        with self.assertRaises(ValueError):
            self.run_installer()
        self.assertEqual((self.root / 'web/other-site.html').read_text(), 'local content')
        self.assertFalse(self.calls)


class PageLinks(HTMLParser):
    def __init__(self):
        super().__init__()
        self.urls = []

    def handle_starttag(self, tag, attrs):
        for key, value in attrs:
            if key in ('href', 'src') and value:
                self.urls.append(value)


def check_archive(archive, jar):
    with tarfile.open(archive) as tar:
        contents = {item.name.removeprefix('web/'): tar.extractfile(item).read()
                    for item in tar if item.name.startswith('web/')}
    assert {'index.html', 'account.html', 'special-claims.js'} <= contents.keys()
    for name, data in contents.items():
        urls = []
        if name.endswith('.html'):
            page = PageLinks()
            page.feed(data.decode())
            urls = page.urls
        elif name.endswith('.js'):
            urls = re.findall(r"""\bfrom\s+['"](\.[^'"]+)['"]""", data.decode())
        elif name.endswith('.css'):
            urls = re.findall(r"""url\(\s*['"]?([^)'"]+)['"]?\s*\)""", data.decode())
        for url in urls:
            link = urlsplit(url)
            if link.scheme or link.netloc or not link.path:
                continue
            target = posixpath.normpath(posixpath.join(posixpath.dirname(name), link.path))
            if link.path.endswith('/'):
                target = posixpath.normpath(posixpath.join(target, 'index.html'))
            assert target in contents, f'Missing relative asset in {name}: {url}'
    if jar:
        with ZipFile(jar) as z:
            prefix = 'BOOT-INF/classes/static/api/web/'
            embedded = {f.filename[len(prefix):]: z.read(f) for f in z.infolist()
                        if f.filename.startswith(prefix) and not f.is_dir()}
        assert embedded == contents, 'Web files in the offline archive and release JAR differ.'


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path)
    parser.add_argument('--archive', type=Path, required=True)
    args = parser.parse_args()
    packager.package(args.archive)
    check_archive(args.archive, args.jar)
    unittest.main(argv=['test-web-deployment'])
