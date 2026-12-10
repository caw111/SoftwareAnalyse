"""Wire the stable key-encryption secret into the installed Compose application."""
import base64
import fcntl
import os
import secrets
import stat
import tempfile
from pathlib import Path


ROOT = Path("/opt/academic-platform")
NAME = "OPENALEX_QUOTA_MASTER_KEY"


def replace(path, content, mode):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as out:
        tmp = Path(out.name)
        try:
            os.fchmod(out.fileno(), mode)
            out.write(content.encode())
            out.flush()
            os.fsync(out.fileno())
            tmp.replace(path)
        finally:
            tmp.unlink(missing_ok=True)


def prepare(root):
    env_path, compose_path = root / "secrets.env", root / "compose.yml"
    env, compose = env_path.read_text(), compose_path.read_text()
    values = [line.partition("=")[2] for line in env.splitlines() if line.startswith(NAME + "=")]
    if values and (len(values) != 1 or len(base64.b64decode(values[0], validate=True)) != 32):
        raise ValueError("The existing OpenAlex encryption secret is invalid. Restore the original secret.")
    anchor = "      OPENALEX_API_KEY: ${OPENALEX_API_KEY:-}"
    setting = "      OPENALEX_QUOTA_MASTER_KEY: ${OPENALEX_QUOTA_MASTER_KEY:-}"
    if setting not in compose.splitlines() and compose.splitlines().count(anchor) != 1:
        raise ValueError("Cannot identify the OpenAlex API environment in the installed Compose file.")
    if not values:
        secret = base64.b64encode(secrets.token_bytes(32)).decode("ascii")
        replace(env_path, env.rstrip("\n") + "\n" + NAME + "=" + secret + "\n", 0o600)
    if setting not in compose.splitlines():
        updated = compose.replace(anchor + "\n", anchor + "\n" + setting + "\n")
        replace(compose_path, updated, stat.S_IMODE(compose_path.stat().st_mode))


if __name__ == "__main__":
    if os.geteuid() != 0:
        raise SystemExit("Run as root on the project host.")
    with (ROOT / "deploy.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        prepare(ROOT)
    print("OpenAlex quota secret is configured for the next API container.")
