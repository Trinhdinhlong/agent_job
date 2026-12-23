#!/usr/bin/env bash
set -euo pipefail

# One-shot bootstrap script for Oracle Cloud Always Free Ubuntu VM (ARM64 or AMD64)
# Runs the full stack 24/7 via docker-compose.prod.yml (MySQL 8 + Spring Boot + React Nginx + Backup).

echo "[oci-deploy] 1. Installing Docker & Compose plugin if missing..."
if ! command -v docker >/dev/null 2>&1; then
  curl -fsSL https://get.docker.com | sudo sh
  sudo usermod -aG docker "$USER"
  echo "[oci-deploy] Docker installed. If permission error occurs, re-login and re-run."
fi

if [ ! -f ".env" ]; then
  echo "[oci-deploy] ERROR: .env not found. Copy .env.example -> .env and fill required secrets first."
  exit 1
fi

echo "[oci-deploy] 2. Opening firewall ports 80/3000/8080 if ufw is active..."
if command -v ufw >/dev/null 2>&1 && sudo ufw status | grep -q "Status: active"; then
  sudo ufw allow 3000/tcp
  sudo ufw allow 8080/tcp
fi

echo "[oci-deploy] 3. Building and starting full production stack..."
docker compose -f docker-compose.prod.yml up -d --build

echo "[oci-deploy] 4. Waiting for /actuator/health = UP..."
for i in $(seq 1 30); do
  if curl -fsS http://localhost:8080/actuator/health | grep -q '"UP"'; then
    echo "[oci-deploy] SUCCESS! Backend healthy & Frontend live on port ${FRONTEND_PORT:-3000}."
    exit 0
  fi
  sleep 2
done

echo "[oci-deploy] WARNING: Healthcheck timed out. Check: docker logs vlance-copilot-app-prod"
exit 1
