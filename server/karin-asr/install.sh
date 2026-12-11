#!/usr/bin/env bash
# Installs Karin's speech server on this machine. Safe to run twice.
#
#   sudo ./install.sh
#
# What it decides, and prints, instead of guessing silently:
#   * which whisper model fits this machine's RAM (and why);
#   * a random API token, written to .env (the phone needs it);
#   * whether a GPU is present, and starts the GPU compose override if it is;
#   * whether the port is reachable from outside, and what to open if it is not.
set -euo pipefail

cd "$(dirname "$0")"
say() { printf '\n\033[1m%s\033[0m\n' "$*"; }
warn() { printf '\033[33m%s\033[0m\n' "$*"; }
die() { printf '\033[31m%s\033[0m\n' "$*" >&2; exit 1; }

[ "$(id -u)" -eq 0 ] || die "run with sudo: sudo ./install.sh"

# ── docker ───────────────────────────────────────────────────────────────────
if ! command -v docker >/dev/null 2>&1; then
  say "Docker is not installed — installing it from get.docker.com"
  curl -fsSL https://get.docker.com | sh
  systemctl enable --now docker
fi
docker compose version >/dev/null 2>&1 || die "the docker compose plugin is missing (apt install docker-compose-plugin)"
say "Docker: $(docker --version)"

# ── how much machine is this? ────────────────────────────────────────────────
RAM_MB=$(awk '/MemTotal/{printf "%d", $2/1024}' /proc/meminfo)
CPUS=$(nproc)
say "Machine: ${CPUS} vCPU, ${RAM_MB} MB RAM"

if command -v nvidia-smi >/dev/null 2>&1 && nvidia-smi -L 2>/dev/null | grep -q GPU; then
  GPU=$(nvidia-smi --query-gpu=name,memory.total --format=csv,noheader | head -1)
  DEFAULT_MODEL=large-v3
  say "GPU detected: ${GPU} — large-v3 in float16 is the accurate, fast choice"
else
  # The model has to fit in RAM *next to* the rest of the system, so the threshold is generous.
  if   [ "$RAM_MB" -ge 12000 ]; then DEFAULT_MODEL=large-v3
  elif [ "$RAM_MB" -ge 6000  ]; then DEFAULT_MODEL=large-v3-turbo
  elif [ "$RAM_MB" -ge 3500  ]; then DEFAULT_MODEL=medium
  else DEFAULT_MODEL=small
  fi
  say "No GPU — choosing '${DEFAULT_MODEL}' to fit ${RAM_MB} MB of RAM"
fi

# ── configuration ────────────────────────────────────────────────────────────
if [ ! -f .env ]; then
  say "Writing .env with a fresh token"
  TOKEN=$(openssl rand -hex 24 2>/dev/null || head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')
  sed -e "s|^KARIN_TOKEN=.*|KARIN_TOKEN=${TOKEN}|" \
      -e "s|^WHISPER_MODEL=.*|WHISPER_MODEL=${DEFAULT_MODEL}|" \
      .env.example > .env
  chmod 600 .env
else
  say ".env already exists — keeping it (token and model unchanged)"
fi
# shellcheck disable=SC1091
set -a; . ./.env; set +a

# ── start ────────────────────────────────────────────────────────────────────
COMPOSE=(docker compose -f docker-compose.yml)
if command -v nvidia-smi >/dev/null 2>&1 && nvidia-smi -L 2>/dev/null | grep -q GPU; then
  if docker info 2>/dev/null | grep -qi nvidia; then
    COMPOSE+=(-f docker-compose.gpu.yml)
  else
    warn "A GPU exists but the NVIDIA container runtime is not configured; running on CPU."
    warn "Fix with: apt install nvidia-container-toolkit && systemctl restart docker"
  fi
fi

say "Building and starting (the first start downloads the model — minutes, not seconds)"
"${COMPOSE[@]}" up -d --build

say "Waiting for the model to load (up to 25 minutes on the first run)"
for attempt in $(seq 1 150); do
  body=$(curl -fsS -m 5 -H "Authorization: Bearer ${KARIN_TOKEN}" "http://127.0.0.1:${LISTEN_PORT:-8080}/health" 2>/dev/null || true)
  if printf '%s' "$body" | grep -q '"ready":true'; then
    say "Ready: $body"
    break
  fi
  if [ $((attempt % 6)) -eq 0 ]; then
    printf '  … %ss: %s\n' "$((attempt * 10))" "$(printf '%s' "$body" | head -c 200)"
  fi
  sleep 10
done

# ── is it reachable? ─────────────────────────────────────────────────────────
PORT=${LISTEN_PORT:-8080}
if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -q "Status: active"; then
  ufw allow "${PORT}/tcp" >/dev/null 2>&1 || warn "could not add a ufw rule for ${PORT}/tcp"
  say "ufw: allowed ${PORT}/tcp"
fi
PUBLIC_IP=$(curl -fsS -m 5 https://checkip.amazonaws.com 2>/dev/null | tr -d '\n' || true)

cat <<SUMMARY

────────────────────────────────────────────────────────────
 Address for the app :  http://${PUBLIC_IP:-<this-machine-ip>}:${PORT}
 Token               :  ${KARIN_TOKEN}
 Model               :  ${WHISPER_MODEL}  (${WHISPER_DEVICE:-auto})
 Logs                :  docker compose logs -f
 Self test           :  sudo ./selftest.sh            (or: sudo ./selftest.sh sample.wav)
────────────────────────────────────────────────────────────

If the health check passes on this machine but the phone cannot reach it, the port is closed in front of
the machine — on AWS that is the **security group** (inbound TCP ${PORT} from your phone's network), not
the OS firewall. Nothing in this script can open that for you.

SUMMARY
