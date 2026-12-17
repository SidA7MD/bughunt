# Production server

One small Linux server behind Cloudflare Tunnel (ADR 0011, system design section 13): PostgreSQL, the backend with Gemini, Caddy with the built web application, and `cloudflared`. No inbound port is opened. The images are the ones of the local staging (`deploy/README.md`); every pinned image has a `linux/amd64` and a `linux/arm64` build, so an ARM server works.

This guide uses an Oracle Cloud Always Free VM. Any Ubuntu server with 2 vCPU and 4 GB RAM works the same way.

## 1. Create the server

1. Create an Oracle Cloud account and choose the home region. The free resources exist only in that region.
2. Compute, Instances, Create instance: image Ubuntu 24.04, shape `VM.Standard.A1.Flex` (Ampere, ARM), 2 OCPU and 12 GB memory. Keep the default network. Download the SSH key.
3. If Oracle answers "Out of capacity", try another availability domain or try again later.
4. Open nothing in the security list: SSH (22) is open by default, and the tunnel needs no inbound port.

```bash
ssh -i <downloaded-key> ubuntu@<public-ip>
```

## 2. Install Docker, rootless, for a `prod` user

Section 13.1: production runs under its own Linux user with its own rootless Docker daemon.

```bash
# As ubuntu: Docker from Docker's apt repository.
sudo apt-get update && sudo apt-get install -y ca-certificates curl git uidmap systemd-container
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo $VERSION_CODENAME) stable" | sudo tee /etc/apt/sources.list.d/docker.list
sudo apt-get update && sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin docker-ce-rootless-extras

# No root daemon: only the rootless one of each user.
sudo systemctl disable --now docker.service docker.socket

# The prod user, whose services keep running after logout and start at boot.
sudo adduser --disabled-password --gecos "" prod
sudo loginctl enable-linger prod
sudo machinectl shell prod@
```

```bash
# As prod.
dockerd-rootless-setuptool.sh install
echo 'export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock' >> ~/.bashrc && source ~/.bashrc
systemctl --user enable docker
docker info --format '{{.SecurityOptions}}'   # shows name=rootless
```

## 3. Get the code

The repository is private: give the server a read-only deploy key.

```bash
# As prod.
ssh-keygen -t ed25519 -N "" -f ~/.ssh/id_ed25519
cat ~/.ssh/id_ed25519.pub
```

On GitHub: repository Settings, Deploy keys, Add deploy key, paste the key, leave "Allow write access" unchecked.

```bash
git clone --branch development git@github.com:SidA7MD/bughunt.git ~/bughunt
cd ~/bughunt
```

## 4. Secrets

`deploy/server.env` is ignored by git. New keys for this server: never the staging ones (docs/07-security.md section 6).

```bash
docker run --rm -v "$PWD/backend/tools:/tools:ro" \
  eclipse-temurin:25-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 \
  java /tools/GenerateKeys.java > deploy/server.env
echo "BUGHUNT_DB_PASSWORD=$(openssl rand -hex 24)" >> deploy/server.env
chmod 600 deploy/server.env
nano deploy/server.env
```

Add these lines:

```bash
BUGHUNT_LLM_API_KEY=<your Gemini key>
BUGHUNT_LLM_STUDENT_MODEL=gemini-3.6-flash
BUGHUNT_LLM_JUDGE_MODEL=gemini-3.6-flash
BUGHUNT_LLM_GUARD_MODEL=gemini-3.5-flash-lite
```

The free tier allows about 20 requests a day per model (ADR 0014): use the demo key on the demo day.

## 5. Choose the tunnel

| | Named tunnel (`--profile named`) | Quick tunnel (`--profile quick`) |
| --- | --- | --- |
| Needs | A Cloudflare account and a domain on Cloudflare | Nothing |
| Address | Your hostnames, fixed | A random `trycloudflare.com` address, new at each restart |
| SSE | Yes | No: the web app falls back to polling, replies arrive a few seconds later |
| Admin host | Yes, behind Cloudflare Access | No |
| Use | Production and the demo | A first test only (Cloudflare: "for testing and development") |

### Named tunnel

1. Add your domain to Cloudflare (free plan).
2. Zero Trust, Networks, Tunnels, Create a tunnel, type Cloudflared. Copy the token from the install command.
3. Public hostnames: `<domain>` to service `http://web:80`, and `admin.<domain>` to service `http://web:80`.
4. Zero Trust, Access, Applications, add a self-hosted application for `admin.<domain>` with a policy that allows only the team. Copy its Application Audience (AUD) tag.
5. Add to `deploy/server.env`:

```bash
BUGHUNT_TUNNEL_TOKEN=<token>
BUGHUNT_APP_HOST=<domain>
BUGHUNT_ADMIN_HOST=admin.<domain>
BUGHUNT_ADMIN_ACCESS_ISSUER=https://<team>.cloudflareaccess.com
BUGHUNT_ADMIN_ACCESS_AUDIENCE=<AUD tag>
```

## 6. Start

```bash
C="docker compose -f deploy/compose.server.yaml --env-file deploy/server.env"
$C --profile named up -d --build      # or --profile quick
$C ps
$C logs app | grep -i -E 'started|migrat|error'
```

Quick tunnel only, the address:

```bash
$C logs tunnel-quick | grep trycloudflare.com
```

The first build takes several minutes. With `restart: unless-stopped` and linger, the stack comes back after a reboot.

## 7. Check

- `https://<host>/v1/app/config` answers JSON.
- `https://<host>/admin.html` answers 404 on the learner host.
- One full hunt: the student's replies appear without reloading (named tunnel).
- `https://admin.<domain>` asks for Cloudflare Access sign-in first (named tunnel).

## Update

```bash
cd ~/bughunt && git pull
$C exec db pg_dump -U bughunt bughunt | gzip > ~/backup-$(date +%F-%H%M).sql.gz   # before any migration
$C --profile named up -d --build
```

The containers are replaced in place: a few seconds of downtime, SSE streams reconnect with `Last-Event-ID`. The zero-downtime switch and the separate verify job of section 13.2 are not built yet.

## Restore

```bash
gunzip -c ~/backup-<date>.sql.gz | $C exec -T db psql -U bughunt -d bughunt
```

## Stop

```bash
$C --profile named down      # keeps the database volume
```
