#!/usr/bin/env python3
"""The Linux update channels, from an install to an update, with the real apt, dnf and zypper (Docker needed):

    python3 tools/release/test_linux_channels.py out/ [--only debian:13 fedora:latest]

[out/] holds the packages as jpackage made them. They get the channel with a key made here, twice: as this version and
as a next one (9.9.7, 9.9.9). Each distribution then has a network of its own where kadansplanning.com is nginx with
the site's own configuration, and github.com a folder of releases: the packages are the ones a person would install,
their addresses unchanged. About two minutes; the release workflow runs it on every pull request that touches it.
"""
import argparse
import os
import shutil
import subprocess
import sys
import tempfile
import time
import uuid
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import linux_repos as repos  # noqa: E402

OLD, SPOILED, NEW = "9.9.7", "9.9.8", "9.9.9" # in that order: apt never goes back to an index older than the one it has
PASSPHRASE = "throwaway"
TEMPLATE = repos.ROOT / "deploy" / "nginx" / "site-https.conf.template"
APT = ["ubuntu:22.04", "ubuntu:24.04", "debian:12", "debian:13"]
RPM = ["fedora:latest", "opensuse/tumbleweed"]

GITHUB = """
server {
    listen 443 ssl;
    server_name github.com;
    ssl_certificate     /test/tls/server.pem;
    ssl_certificate_key /test/tls/server.key;
    location /andyrub18/kadans/releases/latest/download/ { alias /test/releases/latest/; }
    location /andyrub18/kadans/releases/download/        { alias /test/releases/; }
}
"""

# Each distribution with what Kadans needs and without its own mirrors, which are slow or away now and then: asked
# once, here (Docker keeps the result), so that the checks see Kadans' channel and nothing else. The folders are the ones
# a desktop has.
PREPARE = "mkdir -p /usr/share/desktop-directories /usr/share/applications /etc/xdg/menus && "
APT_IMAGE = "COPY kadans-linux-amd64.deb /tmp/\nRUN " + PREPARE + """apt-get update && DEBIAN_FRONTEND=noninteractive \\
    apt-get install -y --no-install-recommends ca-certificates curl /tmp/kadans-linux-amd64.deb && \\
    apt-get purge -y kadans && rm -rf /etc/apt/sources.list /etc/apt/sources.list.d/* /var/lib/apt/lists/* /tmp/*
"""
DNF_IMAGE = "RUN " + PREPARE + """dnf install -y --setopt=install_weak_deps=False curl ca-certificates \\
    desktop-file-utils xdg-utils && rm -f /etc/yum.repos.d/*
"""
ZYPPER_IMAGE = "RUN " + PREPARE + """zypper -n --gpg-auto-import-keys install --no-recommends curl ca-certificates \\
    desktop-file-utils xdg-utils && rm -f /etc/zypp/repos.d/* /etc/zypp/services.d/*
"""

# What every distribution's script starts with. `release` moves "latest", as publishing a GitHub Release does.
COMMON = """
set -eu
release() { ln -sfn "$1" /test/releases/latest; }
step() { echo "== $*"; }
fail() { echo "FAILED: $*"; exit 1; }
# Where xdg-utils puts it depends on the distribution (Fedora: /usr/local).
menu() { ls /usr/share/applications /usr/local/share/applications 2>/dev/null | grep -qi kadans; }
"""

APT_SCRIPT = COMMON + """
export DEBIAN_FRONTEND=noninteractive
SOURCE=/etc/apt/sources.list.d/kadans.sources
KEY=/usr/share/keyrings/kadans.asc
version() { dpkg-query -W -f '${Version}' kadans; }
candidate() { apt-cache policy kadans | sed -n 's/ *Candidate: //p'; }
quiet_update() { apt-get update >/tmp/update 2>&1 || { cat /tmp/update; fail "apt update"; }
                 ! grep -E '^(W|E|N):' /tmp/update || fail "apt update complains"; }
cp /test/tls/ca.pem /usr/local/share/ca-certificates/kadans-test.crt && update-ca-certificates >/dev/null 2>&1

step "from a Kadans without a channel to one that has it"
apt-get install -y -qq /test/plain/kadans-linux-amd64.deb >/dev/null
[ ! -e $SOURCE ] || fail "the plain package has a source"
release v%(old)s
apt-get install -y -qq /test/releases/v%(old)s/kadans-linux-amd64.deb >/dev/null
[ -e $SOURCE ] && [ -e $KEY ] || fail "no source after the install"
quiet_update
[ "$(candidate)" = %(old)s ] || fail "candidate $(candidate)"

step "a tampered index, a tampered package and somebody else's signature are refused"
for bad in index package key; do
    release bad-$bad
    apt-get update >/tmp/update 2>&1 || true
    apt-get upgrade -y >>/tmp/update 2>&1 || true
    [ "$(version)" = %(old)s ] || fail "$bad: updated to $(version)"
    grep -E '^(W|E|Err)' /tmp/update | head -3
    grep -qE '^(W|E|Err)' /tmp/update || { cat /tmp/update; fail "$bad: nothing said"; }
done

step "a release arrives with the system's updates"
release v%(new)s
quiet_update
apt-get upgrade -y -qq >/dev/null
[ "$(version)" = %(new)s ] || fail "still $(version)"
[ -x /opt/kadans/bin/Kadans ] || fail "no launcher"
menu || fail "no menu entry after the update"

step "removed, installed again, purged"
apt-get remove -y -qq kadans >/dev/null
[ ! -e $SOURCE ] && [ -e $SOURCE.disabled ] || fail "the source outlives Kadans"
quiet_update
apt-get install -y -qq /test/releases/v%(old)s/kadans-linux-amd64.deb >/dev/null
[ -e $SOURCE ] && [ ! -e $SOURCE.disabled ] || fail "the source did not come back"

step "turned off by the person, and left off by an update"
sed -i 's/^Enabled: yes/Enabled: no/' $SOURCE
quiet_update
[ "$(candidate)" = %(old)s ] || fail "turned off, yet offers $(candidate)"
apt-get install -y -qq /test/releases/v%(new)s/kadans-linux-amd64.deb >/dev/null </dev/null
grep -q '^Enabled: no' $SOURCE || fail "the update turned it on again"

step "deleted by the person, and not brought back"
rm $SOURCE
apt-get install -y -qq --reinstall /test/releases/v%(new)s/kadans-linux-amd64.deb >/dev/null
[ ! -e $SOURCE ] || fail "the update brought it back"
apt-get purge -y -qq kadans >/dev/null
[ -z "$(ls /etc/apt/sources.list.d | grep kadans)" ] && [ ! -e $KEY ] || fail "a purge leaves something"

step "the channel added by hand first, as the site says"
curl -fsSLo $KEY https://kadansplanning.com/apt/kadans.asc
curl -fsSLo $SOURCE https://kadansplanning.com/apt/kadans.sources
quiet_update
apt-get install -y -qq --no-install-recommends kadans >/dev/null </dev/null
[ "$(version)" = %(new)s ] || fail "installed $(version)"
echo PASSED
"""

RPM_SCRIPT = COMMON + """
version() { rpm -q --qf '%%{VERSION}' kadans; }
if command -v zypper >/dev/null; then
    cp /test/tls/ca.pem /etc/pki/trust/anchors/kadans-test.pem && update-ca-certificates
    REPO=/etc/zypp/repos.d/kadans.repo
    file() { zypper -qn --no-gpg-checks install --allow-unsigned-rpm --no-recommends "$1"; }
    update() { zypper -n --gpg-auto-import-keys refresh -f kadans && zypper -n update --repo kadans; }
    add() { zypper -n --gpg-auto-import-keys install --no-recommends kadans; }
    remove() { zypper -qn remove kadans; }
else
    cp /test/tls/ca.pem /etc/pki/ca-trust/source/anchors/kadans-test.pem && update-ca-trust
    REPO=/etc/yum.repos.d/kadans.repo
    file() { dnf install -yq --setopt=install_weak_deps=False "$1"; }
    update() { dnf upgrade -y --refresh kadans; }
    add() { dnf install -y --setopt=install_weak_deps=False kadans; }
    remove() { dnf remove -yq --no-autoremove kadans; }
fi
KEY=/etc/pki/rpm-gpg/RPM-GPG-KEY-kadans

step "from a Kadans without a channel to one that has it"
file /test/plain/kadans-linux-x86_64.rpm >/dev/null
menu || fail "no menu entry after the first install"
[ ! -e $REPO ] || fail "the plain package has a repository"
release v%(old)s
file /test/releases/v%(old)s/kadans-linux-x86_64.rpm >/dev/null
[ "$(version)" = %(old)s ] && [ -e $REPO ] && [ -e $KEY ] || fail "no repository after the install"
menu || fail "no menu entry after the first update"

step "a tampered index, a tampered package and somebody else's signature are refused"
for bad in index package key; do
    release bad-$bad
    update >/tmp/update 2>&1 && said=no || said=yes
    [ "$(version)" = %(old)s ] || fail "$bad: updated to $(version)"
    grep -iE "error|fail|bad|warning|signature|doesn't match" /tmp/update | head -3
    grep -qiE "error|fail|bad|warning|signature|doesn't match" /tmp/update || { cat /tmp/update; fail "$bad: nothing said"; }
done

step "a release arrives with the system's updates"
release v%(new)s
update >/tmp/update 2>&1 || { cat /tmp/update; fail "the update"; }
[ "$(version)" = %(new)s ] || { cat /tmp/update; fail "still $(version)"; }
[ -x /opt/kadans/bin/Kadans ] || fail "no launcher"
menu || fail "no menu entry after the update"

step "turned off by the person, and left off by an update"
remove >/dev/null
! menu || fail "the menu entry outlives Kadans"
[ ! -e $REPO ] || fail "the repository outlives Kadans"
file /test/releases/v%(old)s/kadans-linux-x86_64.rpm >/dev/null
sed -i 's/^enabled=1/enabled=0/' $REPO
file /test/releases/v%(new)s/kadans-linux-x86_64.rpm >/dev/null
grep -q '^enabled=0' $REPO || fail "the update turned it on again"
remove >/dev/null
rm -f $REPO $REPO.rpmsave
[ ! -e $KEY ] || fail "the key outlives Kadans"

step "the channel added by hand first, as the site says"
mkdir -p "$(dirname $KEY)"
curl -fsSLo $KEY https://kadansplanning.com/rpm/kadans.asc
curl -fsSLo $REPO https://kadansplanning.com/rpm/kadans.repo
add >/tmp/update 2>&1 || { cat /tmp/update; fail "installing from the repository"; }
[ "$(version)" = %(new)s ] || fail "installed $(version)"
echo PASSED
"""


def sh(*command, **options):
    return subprocess.run([str(c) for c in command], check=True, capture_output=True, text=True, **options).stdout


def make_key(folder, name):
    """A key like the owner's (DEPLOYMENT → The Linux update channels), of no worth."""
    home = Path(tempfile.mkdtemp(prefix="kadans-gpg-"))  # short: gpg-agent's socket lives in it
    gpg = ["gpg", "--homedir", home, "--batch", "--pinentry-mode", "loopback", "--passphrase", PASSPHRASE]
    sh(*gpg, "--quick-gen-key", f"Kadans ({name}) <test@example.invalid>", "rsa4096", "sign", "never")
    public = folder / f"{name}.asc"
    public.write_text(sh(*gpg, "--armor", "--export"))
    secret = sh(*gpg, "--armor", "--export-secret-keys")
    subprocess.run(["gpgconf", "--homedir", str(home), "--kill", "all"], capture_output=True)
    shutil.rmtree(home, ignore_errors=True)
    return public, secret


def make_certificates(folder):
    folder.mkdir(parents=True)
    sh("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=Kadans test CA",
       "-addext", "basicConstraints=critical,CA:TRUE", "-keyout", folder / "ca.key", "-out", folder / "ca.pem")
    sh("openssl", "req", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=kadansplanning.com",
       "-keyout", folder / "server.key", "-out", folder / "server.csr")
    (folder / "san").write_text("subjectAltName=DNS:kadansplanning.com,DNS:github.com\n")
    sh("openssl", "x509", "-req", "-in", folder / "server.csr", "-CA", folder / "ca.pem", "-CAkey", folder / "ca.key",
       "-CAcreateserial", "-days", "2", "-extfile", folder / "san", "-out", folder / "server.pem")


def make_release(packages, target, version, public, secret, now):
    target.mkdir(parents=True)
    for name in (repos.DEB, repos.RPM):
        shutil.copyfile(packages / name, target / name)
    repos.add_channel(target, public, version)
    repos.publish(target, version, secret, PASSPHRASE, public, now)
    dated(target, now)


def dated(folder, now):
    """Releases come days apart: apt asks for an index only if it changed since the one it has."""
    for file in folder.iterdir():
        os.utime(file, (now.timestamp(), now.timestamp()))


def spoiled(file):
    """[file] with one bit changed, as someone on GitHub's side could do."""
    data = bytearray(file.read_bytes())
    data[len(data) // 2] ^= 1
    file.write_bytes(data)


def make_site(folder, public):
    for kind, source in [("apt", "kadans.sources"), ("rpm", "kadans.repo")]:
        (folder / kind).mkdir(parents=True)
        shutil.copyfile(repos.CHANNEL / source, folder / kind / source)
        shutil.copyfile(public, folder / kind / "kadans.asc")


def prepared(image, stage):
    recipe = APT_IMAGE if image in APT else ZYPPER_IMAGE if "suse" in image else DNF_IMAGE
    tag = "kadans-channel-" + image.replace("/", "-").replace(":", "-")
    for left in (2, 1, 0):
        try:
            sh("docker", "build", "-q", "-t", tag, "-f", "-", stage / "test" / "plain", input=f"FROM {image}\n{recipe}", timeout=400)
            return tag
        except subprocess.SubprocessError:
            if not left:
                raise


def check(image, stage):
    """One distribution, on its own network and with its own copy of what is served (it moves "latest")."""
    name = f"kadans-channel-{uuid.uuid4().hex[:8]}"
    started = time.monotonic()
    mine = stage / name
    shutil.copytree(stage / "test", mine, copy_function=os.link)
    script = (APT_SCRIPT if image in APT else RPM_SCRIPT) % {"old": OLD, "new": NEW}
    (mine / "check.sh").write_text(script)
    try:
        ready = prepared(image, stage)
        started = time.monotonic()
        sh("docker", "network", "create", name)
        sh("docker", "run", "-d", "--name", f"{name}-web", "--network", name,
           "--network-alias", "kadansplanning.com", "--network-alias", "github.com", "-v", f"{mine}:/test:ro",
           "-v", f"{mine}/nginx:/etc/nginx/conf.d:ro", "-v", f"{mine}/tls.conf:/etc/nginx/kadans/tls.conf:ro",
           "-v", f"{mine}/tls:/etc/letsencrypt/live/kadansplanning.com:ro",
           "-v", f"{mine}/site:/usr/share/nginx/kadans-site/public:ro", "nginx:alpine")
        done = subprocess.run(["docker", "run", "--rm", "--name", name, "--network", name, "-v", f"{mine}:/test", ready,
                               "sh", "/test/check.sh"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=300)
        passed = done.returncode == 0 and done.stdout.rstrip().endswith("PASSED")
        return image, passed, done.stdout, time.monotonic() - started
    except (subprocess.SubprocessError, OSError) as e:
        return image, False, f"{e}\n{getattr(e, 'stderr', '') or ''}", time.monotonic() - started
    finally:
        for command in (["rm", "-f", name], ["rm", "-f", f"{name}-web"], ["network", "rm", name]):
            subprocess.run(["docker", *command], capture_output=True)
        shutil.rmtree(mine, ignore_errors=True)


def make_stage(packages, stage):
    test = stage / "test"
    releases = test / "releases"
    now = datetime.now(timezone.utc)
    public, secret = make_key(stage, "test")
    other_public, other_secret = make_key(stage, "somebody-else")
    make_certificates(test / "tls")
    (test / "plain").mkdir()
    for name in (repos.DEB, repos.RPM):
        shutil.copyfile(packages / name, test / "plain" / name)
    versions = [(OLD, now - timedelta(days=3)), (SPOILED, now - timedelta(days=2)), (NEW, now - timedelta(days=1))]
    with ThreadPoolExecutor(3) as pool:
        list(pool.map(lambda v: make_release(packages, releases / f"v{v[0]}", v[0], public, secret, v[1]), versions))
    # An index changed after it was signed, a whole release signed by a key that is not Kadans', and a package changed
    # after its index was written.
    shutil.copytree(releases / f"v{NEW}", releases / "bad-index")
    for index in [releases / "bad-index" / "apt-Packages", *(releases / "bad-index").glob("rpm-*-primary.xml.gz")]:
        spoiled(index)
    shutil.copytree(releases / f"v{NEW}", releases / "bad-key")
    repos.publish(releases / "bad-key", NEW, other_secret, PASSPHRASE, other_public)
    shutil.copytree(releases / f"v{SPOILED}", releases / "bad-package")
    for package in (repos.DEB, repos.RPM):
        spoiled(releases / f"v{SPOILED}" / package)
    make_site(test / "site", public)
    (test / "nginx").mkdir()
    site = TEMPLATE.read_text().replace("${KADANS_SITE_DOMAIN}", "kadansplanning.com")
    site = site.replace("fullchain.pem", "server.pem").replace("privkey.pem", "server.key")
    (test / "nginx" / "site.conf").write_text(site)
    (test / "nginx" / "github.conf").write_text(GITHUB)
    shutil.copyfile(TEMPLATE.parent / "tls.conf", test / "tls.conf")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("packages", type=Path)
    parser.add_argument("--only", nargs="+", default=APT + RPM)
    parser.add_argument("--stage", type=Path, help="build here and keep it, or use what an earlier run built")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="kadans-channels-", ignore_cleanup_errors=True) as scratch:
        stage = args.stage or Path(scratch)
        if not (stage / "test").exists():
            make_stage(args.packages, stage)
        with ThreadPoolExecutor(4) as pool:
            running = [pool.submit(check, image, stage) for image in args.only]
            failed = 0
            for done in as_completed(running):
                image, passed, said, seconds = done.result()
                failed += not passed
                print(f"\n######## {image}: {'passed' if passed else 'FAILED'} ({seconds:.0f} s)\n{said}", flush=True)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
