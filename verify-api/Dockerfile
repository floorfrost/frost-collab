FROM node:22-alpine
WORKDIR /app
COPY package.json tsconfig.json ./
RUN npm install --omit=dev
COPY src ./src
RUN npx tsc
EXPOSE 3080
CMD ["node", "dist/src/server.js"]
