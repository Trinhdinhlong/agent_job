# Stage 1: Build React + Vite + TypeScript bundle
FROM node:22-alpine AS builder
WORKDIR /app

COPY package.json tsconfig.json vite.config.ts index.html ./
RUN npm install --no-audit --no-fund

COPY src ./src
RUN npm run build

# Stage 2: Serve static SPA + reverse-proxy /api/ to Spring Boot backend
FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 80
