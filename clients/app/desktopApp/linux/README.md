# The Linux update channels

What makes Kadans' updates come with the system's (docs/DEPLOYMENT.md → The Linux update channels).
`tools/release/linux_repos.py` puts these files in the packages, and `site/generate.py` serves them for someone who
adds the channel by hand.

| File | Where the package puts it |
|------|---------------------------|
| `kadans.sources` | `.deb`: `/etc/apt/sources.list.d/kadans.sources` |
| `kadans.repo` | `.rpm`: `/etc/yum.repos.d/kadans.repo` (openSUSE: copied to `/etc/zypp/repos.d/`) |
| `kadans.asc` | the **public** signing key: `/usr/share/keyrings/kadans.asc`, `/etc/pki/rpm-gpg/RPM-GPG-KEY-kadans` |

`kadans.asc` is the switch. While it is not here, packages are built without a channel, a release publishes no
repository and the site does not speak of one. Once it is, a release stops unless it can sign with the matching
private key, which is never in this repository.

Leave `kadans.sources` as it is unless there is no other way: on a computer where the person edited theirs, a changed
file makes apt stop and ask which one to keep.
