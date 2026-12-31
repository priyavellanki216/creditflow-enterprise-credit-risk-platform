FROM node:22.19-alpine AS build
WORKDIR /app
COPY package*.json ./
RUN npm ci
COPY . .
RUN npm run build
FROM nginx:1.28-alpine
COPY --from=build /app/dist/browser /usr/share/nginx/html
COPY default.conf.template /etc/nginx/templates/default.conf.template
ENV API_HOST=api
EXPOSE 8088
