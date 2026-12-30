FROM node:22-alpine

ENV NODE_ENV=production
ENV TZ=Asia/Tokyo
ENV PORT=3000

RUN apk add --no-cache tzdata

WORKDIR /app
COPY package.json server.js ./
COPY lib ./lib
COPY public ./public

RUN mkdir -p /app/data

EXPOSE 3000
CMD ["node", "server.js"]
