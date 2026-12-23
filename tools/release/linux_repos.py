#!/usr/bin/env python3
"""Kadans' apt and dnf repositories, for .github/workflows/release.yml (docs/DEPLOYMENT.md → The Linux update channels):

    python3 tools/release/linux_repos.py channel out/   # the .deb and the .rpm register the channel they are updated from
    python3 tools/release/linux_repos.py publish out/   # signs the .rpm, writes and signs both repositories' indexes

Run on a folder holding the packages under their published names. Both do nothing while the public key,
clients/app/desktopApp/linux/kadans.asc, is not in the repository. `publish` signs with the private key in
KADANS_SIGNING_KEY (armored) and its passphrase in KADANS_SIGNING_PASSPHRASE, and refuses any key but the public one's.

A repository is a few small files of the GitHub Release (apt-*, rpm-*), beside the packages; the site's nginx sends
https://kadansplanning.com/apt/ and /rpm/ to the latest release's. Needs dpkg-deb, rpm, rpmbuild, createrepo_c and gpg.
"""
import argparse
import hashlib
import os
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
from contextlib import contextmanager
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from release import ROOT, ReleaseError, app_version  # noqa: E402

CHANNEL = ROOT / "clients" / "app" / "desktopApp" / "linux"
KEY = CHANNEL / "kadans.asc"
DEB = "kadans-linux-amd64.deb"
RPM = "kadans-linux-x86_64.rpm"

APT_SOURCE = "etc/apt/sources.list.d/kadans.sources"
APT_KEY = "usr/share/keyrings/kadans.asc"
DNF_REPO = "etc/yum.repos.d/kadans.repo"
RPM_KEY = "etc/pki/rpm-gpg/RPM-GPG-KEY-kadans"
ZYPP_REPO = "etc/zypp/repos.d/kadans.repo"

# The source is a conffile: dpkg keeps what the person wrote in it, and never brings back one they deleted. It names a
# key that leaves with Kadans, so a removal sets it aside (apt says nothing of a .disabled file) and an install
# brings it back.
PREINST = f"""
if [ "$1" = install ] && [ -e /{APT_SOURCE}.disabled ] && [ ! -e /{APT_SOURCE} ]; then
    mv /{APT_SOURCE}.disabled /{APT_SOURCE}
fi
"""
POSTRM = f"""
if [ "$1" = remove ] && [ -e /{APT_SOURCE} ]; then
    mv /{APT_SOURCE} /{APT_SOURCE}.disabled
elif [ "$1" = purge ]; then
    rm -f /{APT_SOURCE}.disabled
fi
"""
# openSUSE's zypper reads a folder of its own; it looks for updates by itself only when told to (autorefresh).
RPM_POST = f"""
if [ -d /etc/zypp/repos.d ] && [ ! -e /{ZYPP_REPO} ]; then
    {{ cat /{DNF_REPO}; echo autorefresh=1; }} > /{ZYPP_REPO}
fi
"""
RPM_POSTUN = f"""
if [ "$1" = 0 ]; then
    rm -f /{ZYPP_REPO}
fi
"""


def run(*command, **options):
    try:
        return subprocess.run([str(c) for c in command], check=True, capture_output=True, text=True, **options).stdout
    except FileNotFoundError:
        raise ReleaseError(f"{command[0]} is not installed")
    except subprocess.CalledProcessError as e:
        raise ReleaseError(f"{command[0]} failed ({e.returncode}):\n{e.stdout}{e.stderr}".rstrip())


def put(source, target):
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, target)
    target.chmod(0o644)


def tree_modes(root):
    """What dpkg and rpm install, whatever the umask here."""
    for folder in [root, *(p for p in root.rglob("*") if p.is_dir() and not p.is_symlink())]:
        folder.chmod(0o755)


# --- the packages register their channel -----------------------------------------------------------------------------


def with_lines(script, lines):
    """A maintainer script of jpackage's, with [lines] run first: it ends with exit 0, so nothing can follow it."""
    head, found, rest = script.partition("\nset -e\n")
    if not found:
        raise ReleaseError("a maintainer script of the .deb no longer has 'set -e': jpackage changed, look at it")
    return f"{head}{found}{lines}{rest}"


def deb_with_channel(deb, key, version=None):
    """[version]: another version number, for the tests' next release."""
    with tempfile.TemporaryDirectory() as scratch:
        root = Path(scratch) / "root"
        run("dpkg-deb", "-R", deb, root)
        control = root / "DEBIAN"
        if (root / APT_SOURCE).exists():
            raise ReleaseError(f"{deb.name} has its channel already")
        put(CHANNEL / "kadans.sources", root / APT_SOURCE)
        put(key, root / APT_KEY)
        (control / "conffiles").write_text(f"/{APT_SOURCE}\n")
        for name, lines in [("preinst", PREINST), ("postrm", POSTRM)]:
            script = control / name
            script.write_text(with_lines(script.read_text(), lines))
        if version:
            text = (control / "control").read_text()
            (control / "control").write_text(re.sub(r"(?m)^Version: .*$", f"Version: {version}", text))
        tree_modes(root)
        # The compression jpackage's own dpkg-deb chose: the .deb installs where it did.
        members = run("ar", "t", deb).split()
        zstd = "data.tar.zst" in members
        run("dpkg-deb", "--root-owner-group", "-Zzstd" if zstd else "-Zxz", "-b", root, deb)


def rpm_with_channel(rpm, key, version=None):
    """An .rpm cannot be edited: it is built again from its own files, fields and scripts, with the channel's."""
    def field(tag):
        return run("rpm", "-qp", "--nosignature", "--qf", f"%{{{tag}}}", rpm)

    def script(tag):
        # A percent sign means something to rpmbuild, as nothing in what jpackage wrote is meant to.
        text = field(tag)
        return "" if text == "(none)" else text.replace("%", "%%")

    with tempfile.TemporaryDirectory() as scratch:
        scratch = Path(scratch)
        root = scratch / "root"
        root.mkdir()
        with (scratch / "cpio").open("wb") as out:
            subprocess.run(["rpm2cpio", str(rpm)], stdout=out, check=True)
        with (scratch / "cpio").open("rb") as cpio:
            subprocess.run(["cpio", "-idm", "--quiet", "--no-absolute-filenames"], stdin=cpio, cwd=root, check=True)
        if (root / DNF_REPO).exists():
            raise ReleaseError(f"{rpm.name} has its channel already")
        put(CHANNEL / "kadans.repo", root / DNF_REPO)
        put(key, root / RPM_KEY)
        tree_modes(root)
        requires = [line for line in run("rpm", "-qp", "--nosignature", "--requires", rpm).splitlines()
                    if line and not line.startswith(("rpmlib(", "/bin/sh"))]
        spec = f"""%global debug_package %{{nil}}
%global __os_install_post %{{nil}}
%global _build_id_links none
%define _binary_payload w9.gzdio
Name: {field("NAME")}
Version: {version or field("VERSION")}
Release: {field("RELEASE")}
Summary: {field("SUMMARY")}
License: {field("LICENSE")}
Vendor: {field("VENDOR")}
Group: {field("GROUP")}
URL: https://kadansplanning.com
AutoReqProv: no
{"".join(f"Requires: {r}" + chr(10) for r in sorted(set(requires)))}
%description
{field("DESCRIPTION")}

%install
cp -a {root}/. %{{buildroot}}/

%files
%defattr(-,root,root,-)
/opt/kadans
/{RPM_KEY}
%config(noreplace) /{DNF_REPO}

%pre
{script("PREIN")}

%post
{script("POSTIN")}
{RPM_POST}
%preun
{script("PREUN")}

%postun
{script("POSTUN")}
{RPM_POSTUN}"""
        (scratch / "kadans.spec").write_text(spec)
        run("rpmbuild", "-bb", "--quiet", "--target", field("ARCH"), "--define", f"_topdir {scratch}/build",
            "--define", f"_rpmdir {scratch}/rpms", scratch / "kadans.spec")
        built = list((scratch / "rpms").rglob("*.rpm"))
        if len(built) != 1:
            raise ReleaseError(f"rpmbuild made {len(built)} packages from {rpm.name}")
        shutil.move(built[0], rpm)


# --- signing ---------------------------------------------------------------------------------------------------------


def fingerprint(home, *selection):
    lines = run("gpg", "--homedir", home, "--batch", "--with-colons", *selection).splitlines()
    primary = [line.split(":")[9] for before, line in zip(lines, lines[1:])
               if line.startswith("fpr:") and before.startswith(("pub:", "sec:"))]
    if len(primary) != 1:
        raise ReleaseError(f"expected one key, found {len(primary)}")
    return primary[0]


class Signer:
    def __init__(self, home, secret, passphrase, public):
        self.home = home
        self.passphrase = home / "passphrase"
        self.passphrase.touch(mode=0o600)
        self.passphrase.write_text(passphrase)
        self.gpg = ["gpg", "--homedir", home, "--batch", "--yes", "--pinentry-mode", "loopback",
                    "--passphrase-file", self.passphrase]
        run(*self.gpg, "--import", input=secret)
        self.key = fingerprint(home, "--list-secret-keys")
        expected = fingerprint(home, "--show-keys", public)
        if self.key != expected:
            raise ReleaseError(f"the signing key is {self.key}, but {public.name} is {expected}: every installed Kadans "
                               "would refuse this release")
        self.keyring = home / "public.gpg"
        run("gpg", "--homedir", home, "--batch", "--dearmor", "-o", self.keyring, public)

    def sign(self, source, target, how):
        run(*self.gpg, "-u", self.key, "--digest-algo", "SHA512", *how, "-o", target, source)

    def sign_rpm(self, rpm):
        # rpm's own signing command, with a gpg that knows this key: how rpm writes that command changes between its
        # versions (rpm 6 no longer names the program twice), so it is not written here.
        gpg = self.home / "gpg"
        gpg.write_text("#!/bin/sh\nexec " + shlex.join(str(part) for part in [shutil.which("gpg"), *self.gpg[1:]]) + ' "$@"\n')
        gpg.chmod(0o700)
        run("rpmsign", "--delsign", rpm) # one signature, this key's: rpm 6 would add it beside another
        run("rpmsign", "--define", f"_gpg_name {self.key}", "--define", f"_gpg_path {self.home}",
            "--define", "_openpgp_sign gpg", "--define", f"__gpg {gpg}", "--addsign", rpm)

    def check(self, *files):
        run("gpgv", "--keyring", self.keyring, *files)

    def check_rpm(self, rpm, public):
        database = self.home / "rpmdb"
        run("rpmkeys", "--dbpath", database, "--import", public)
        said = run("rpmkeys", "--dbpath", database, "--checksig", rpm)
        if "signatures OK" not in said:
            raise ReleaseError(f"the .rpm's signature does not check out: {said.strip()}")


@contextmanager
def signer(public, secret, passphrase):
    if not secret.strip():
        raise ReleaseError(f"{public.name} is in the repository, but KADANS_SIGNING_KEY is empty: the release cannot be "
                           "signed (DEPLOYMENT → The Linux update channels)")
    home = Path(tempfile.mkdtemp(prefix="kadans-gpg-"))  # 0700
    try:
        yield Signer(home, secret, passphrase, public)
    finally:
        subprocess.run(["gpgconf", "--homedir", str(home), "--kill", "all"], capture_output=True)
        shutil.rmtree(home, ignore_errors=True)


# --- the repositories ------------------------------------------------------------------------------------------------


def digest(data, algorithm):
    return hashlib.new(algorithm, data).hexdigest()


def apt_packages(control, deb, version):
    """The one package's entry. Its file is the version's own, not the latest's: an index read just before a release
    still names the package it describes."""
    data = deb.read_bytes()
    return (f"{control.strip()}\n"
            f"Filename: v{version}/{deb.name}\n"
            f"Size: {len(data)}\n"
            f"SHA256: {digest(data, 'sha256')}\n"
            f"SHA512: {digest(data, 'sha512')}\n")


def apt_release(packages, now):
    data = packages.encode()
    sums = "".join(f"{name}:\n {digest(data, algorithm)} {len(data)} Packages\n"
                   for name, algorithm in [("SHA256", "sha256"), ("SHA512", "sha512")])
    return ("Origin: Kadans\nLabel: Kadans\nSuite: stable\nCodename: stable\nArchitectures: amd64\n"
            f"Date: {now.strftime('%a, %d %b %Y %H:%M:%S')} UTC\n"
            f"Description: Kadans for Debian, Ubuntu and their relatives\n{sums}")


def publish_apt(folder, version, key, now):
    packages = apt_packages(run("dpkg-deb", "-f", folder / DEB), folder / DEB, version)
    (folder / "apt-Packages").write_text(packages)
    with tempfile.TemporaryDirectory() as scratch:
        release = Path(scratch) / "Release"
        release.write_text(apt_release(packages, now))
        key.sign(release, folder / "apt-InRelease", ["--clearsign"])
    key.check(folder / "apt-InRelease")


def publish_dnf(folder, version, key, public):
    key.sign_rpm(folder / RPM)
    key.check_rpm(folder / RPM, public)
    with tempfile.TemporaryDirectory() as scratch:
        root = Path(scratch)
        put(folder / RPM, root / f"v{version}" / RPM)
        run("createrepo_c", "--no-database", "--general-compress-type=gz", root)
        for file in sorted((root / "repodata").iterdir()):
            shutil.copyfile(file, folder / f"rpm-{file.name}")
    repomd = folder / "rpm-repomd.xml"
    key.sign(repomd, folder / "rpm-repomd.xml.asc", ["--detach-sign", "--armor"])
    key.check(folder / "rpm-repomd.xml.asc", repomd)


def publish(folder, version, secret, passphrase, public=KEY, now=None):
    for old in [*folder.glob("apt-*"), *folder.glob("rpm-*")]:
        old.unlink()
    for name, listing in [(DEB, ["dpkg-deb", "-c"]), (RPM, ["rpm", "-qpl", "--nosignature"])]:
        source = APT_SOURCE if name == DEB else DNF_REPO
        if source not in run(*listing, folder / name):
            raise ReleaseError(f"{name} does not register its channel: run the 'channel' command first")
    with signer(public, secret, passphrase) as key:
        publish_apt(folder, version, key, now or datetime.now(timezone.utc))
        publish_dnf(folder, version, key, public)


def add_channel(folder, public=KEY, version=None):
    deb_with_channel(folder / DEB, public, version)
    rpm_with_channel(folder / RPM, public, version)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("command", choices=["channel", "publish"])
    parser.add_argument("folder", type=Path)
    args = parser.parse_args(argv)
    if not KEY.exists():
        print(f"linux_repos: no {KEY.relative_to(ROOT)} yet: packages without an update channel, no repository")
        return 0
    try:
        if args.command == "channel":
            add_channel(args.folder)
        else:
            publish(args.folder, app_version(), os.environ.get("KADANS_SIGNING_KEY", ""),
                    os.environ.get("KADANS_SIGNING_PASSPHRASE", ""))
    except ReleaseError as e:
        print(f"linux_repos: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
