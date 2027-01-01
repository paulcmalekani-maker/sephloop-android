FROM node:22-bookworm-slim AS build
WORKDIR /app
COPY package.json ./
COPY tsconfig.json ./
RUN npm install
COPY src ./src
RUN npm run build

FROM node:22-bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg ca-certificates fonts-dejavu-core && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev
COPY --from=build /app/dist ./dist
COPY assets ./assets
RUN chown -R node:node /app
USER node
ENV NODE_ENV=production
CMD ["node", "dist/index.js"]
