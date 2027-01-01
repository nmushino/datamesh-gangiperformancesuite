# 画面操作を記録するブラウザ。Gangi Performance Suite と同じ Pod で動かし、外には公開しない。
FROM mcr.microsoft.com/playwright:v1.66.1-noble
RUN apt-get update && apt-get install -y --no-install-recommends x11vnc xvfb novnc fonts-noto-cjk && rm -rf /var/lib/apt/lists/*
WORKDIR /app
RUN npm install --omit=dev playwright@1.66.1
COPY server.js replay.js measure.js actions.js ./
RUN mkdir -p /tmp/.X11-unix && chmod 1777 /tmp/.X11-unix
ENV HOME=/tmp
USER 1001
CMD ["node", "server.js"]
