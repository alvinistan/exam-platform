# Production: https://edubito.com

| Branch | Site | Server secrets |
| --- | --- | --- |
| `deploy` | https://leenexlabs.duckdns.org (test site) | `EC2_*` |
| `production` | https://edubito.com | `PRODUCTION_EC2_*` |

## What happens on a release

A push to `deploy` runs `ci.yml`: all checks, the images, then the test site and its own checks. Only if every step passes,
the `production` branch moves to the same commit and production gets the same images, straight away and without a question.
To hold a release back, don't merge it into `deploy`.

On the production server the release first checks, before the running site is touched, that

- the server's `PUBLIC_BASE_URL` is `https://edubito.com`,
- ports 80 and 443 aren't used by another Docker project,
- every database could be saved to `~/backups/before-release/` (the last five are kept).

Don't push to `production` yourself. New releases come from `deploy`.

## Set up once

**GitHub** → Settings → Secrets and variables → Actions → New repository secret. The repository is public, so the server's
address belongs here and not in a file: with it, anyone could go around Cloudflare.

| Secret | Value |
| --- | --- |
| `PRODUCTION_EC2_HOST` | The production server's IP address |
| `PRODUCTION_EC2_USER` | The SSH user, often `ubuntu` or `ec2-user` |
| `PRODUCTION_EC2_SSH_PRIVATE_KEY` | A private key made for this, whose public half is in the server's `~/.ssh/authorized_keys` |
| `PRODUCTION_EC2_KNOWN_HOSTS` | The output of `ssh-keyscan -t ed25519 <the IP address>` |

Compare the last one with the server itself: `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` there must show the same
fingerprint as `ssh-keyscan -t ed25519 <IP> | ssh-keygen -lf -`.

**AWS:** SSH (port 22) must be reachable from GitHub's runners, whose addresses change. Allow key sign-in only.

**The server** needs Docker with Compose 2.24 or later, Python 3, and `~/exam-platform/.env` with at least:

- `SITE_ADDRESS=edubito.com, www.edubito.com` and `PUBLIC_BASE_URL=https://edubito.com`
- its own database passwords, `IDENTITY_JWT_SIGNING_KEYS`, `CATALOG_MEDIA_SIGNING_KEY`, Google keys and
  `ADMIN_BOOTSTRAP_EMAIL`. Never copy the test site's secrets.

**Cloudflare:** SSL/TLS mode "Full (strict)".

**Before the first release:** make a full backup (`BACKUP_AND_RESTORE.md`) and copy it off the server.

## When it goes wrong

- **Production failed, the test site is fine.** Read the job "Deploy production". After fixing the server, run Actions →
  "Deploy production again" with the branch `production` chosen.
- **"The production branch couldn't be moved."** Either `production` holds a commit that `deploy` doesn't, or GitHub refused
  the push because the release changes a workflow file. Move it by hand, then run "Deploy production again":
  `git fetch && git push origin origin/deploy:production`
- **Going back.** Revert the change on `main` and release again. The databases saved before the release are on the server.
