# Frontend image for local full-stack runs. Build context: frontend/
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginx:1.27-alpine
COPY --from=build /app/dist /usr/share/nginx/html
# "deploy" is an additional build context (see docker-compose.yml).
COPY --from=deploy nginx.conf /etc/nginx/conf.d/default.conf
