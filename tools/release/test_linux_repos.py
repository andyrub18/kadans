#!/usr/bin/env python3
"""python3 tools/release/test_linux_repos.py: the Linux repositories' rules that need no packaging tool. What apt, dnf
and zypper make of them is test_linux_channels.py's."""
import configparser
import hashlib
import re
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import linux_repos as repos  # noqa: E402
import release  # noqa: E402

CONTROL = "Package: kadans\nVersion: 1.5.0\nArchitecture: amd64\n\n"
SITE = (repos.ROOT / "deploy" / "nginx" / "site-https.conf.template").read_text()


class LinuxReposTests(unittest.TestCase):
    def setUp(self):
        self.scratch = tempfile.TemporaryDirectory()
        self.dir = Path(self.scratch.name)

    def tearDown(self):
        self.scratch.cleanup()

    def test_the_packages_are_the_releases(self):
        self.assertEqual([repos.DEB, repos.RPM], release.INSTALLERS[:2])

    def test_apts_index_names_the_versions_own_file_and_its_sums(self):
        deb = self.dir / repos.DEB
        deb.write_bytes(b"a package")

        entry = repos.apt_packages(CONTROL, deb, "1.5.0")

        self.assertIn(f"Filename: v1.5.0/{repos.DEB}\nSize: 9\nSHA256: {hashlib.sha256(b'a package').hexdigest()}\n", entry)
        self.assertNotIn("\n\n", entry, "a blank line would end the entry before its file")

        signed = repos.apt_release(entry, datetime(2026, 12, 23, 9, 5, 7, tzinfo=timezone.utc))
        self.assertIn("Date: Wed, 23 Dec 2026 09:05:07 UTC\n", signed)
        self.assertIn(f"SHA256:\n {hashlib.sha256(entry.encode()).hexdigest()} {len(entry.encode())} Packages\n", signed)

    def test_the_source_files_ask_for_signatures_and_name_the_key_the_packages_install(self):
        apt = (repos.CHANNEL / "kadans.sources").read_text()
        self.assertIn(f"Signed-By: /{repos.APT_KEY}\n", apt)
        self.assertIn("URIs: https://kadansplanning.com/apt/\n", apt)
        self.assertNotRegex(apt, r"(?i)trusted|allow-insecure")

        dnf = configparser.ConfigParser()
        dnf.read(repos.CHANNEL / "kadans.repo")
        self.assertEqual("https://kadansplanning.com/rpm/", dnf["kadans"]["baseurl"])
        self.assertEqual(("1", "1"), (dnf["kadans"]["gpgcheck"], dnf["kadans"]["repo_gpgcheck"]))
        self.assertEqual(f"file:///{repos.RPM_KEY}", dnf["kadans"]["gpgkey"])

    def test_nginx_sends_each_address_to_the_file_the_release_has(self):
        rules = [(re.compile(rule), target) for rule, target in
                 re.findall(r"location ~ (\^/(?:apt|rpm|\(\?:apt)\S+) \{\s+return 302 \S+/releases/(\S+);", SITE)]
        self.assertEqual(3, len(rules))

        def sent(address):
            for rule, target in rules:
                if found := rule.search(address):
                    return re.sub(r"\$(\d)", lambda m: found[int(m[1])], target)

        self.assertEqual("latest/download/apt-InRelease", sent("/apt/InRelease"))
        self.assertEqual("latest/download/rpm-repomd.xml.asc", sent("/rpm/repodata/repomd.xml.asc"))
        self.assertEqual(f"download/v1.5.0/{repos.DEB}", sent(f"/apt/v1.5.0/{repos.DEB}"))
        self.assertEqual(f"download/v1.5.0/{repos.RPM}", sent(f"/rpm/v1.5.0/{repos.RPM}"))
        self.assertIsNone(sent("/apt/kadans.asc"), "the site's own file, never GitHub's")
        self.assertIsNone(sent("/rpm/repodata/../../x"))

    def test_a_maintainer_script_runs_the_channels_lines_first(self):
        script = repos.with_lines("#!/bin/sh\nset -e\n\nexit 0\n", repos.POSTRM)
        self.assertLess(script.index("kadans.sources"), script.index("exit 0"))
        with self.assertRaises(release.ReleaseError):
            repos.with_lines("#!/bin/sh\nexit 0\n", repos.POSTRM)

    def test_without_the_public_key_nothing_is_done(self):
        with mock.patch.object(repos, "KEY", repos.CHANNEL / "no-such-key.asc"):
            self.assertEqual(0, repos.main(["publish", str(self.dir)]))
        self.assertEqual([], list(self.dir.iterdir()))

    def test_with_the_public_key_a_release_without_the_private_one_stops(self):
        with self.assertRaises(release.ReleaseError):
            with repos.signer(repos.KEY, " \n", ""):
                pass


if __name__ == "__main__":
    unittest.main()
