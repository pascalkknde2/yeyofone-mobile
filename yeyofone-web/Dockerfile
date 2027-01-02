FROM oven/bun:1.4 AS build
WORKDIR /app
COPY package.json bun.lock ./
RUN bun install --frozen-lockfile
COPY . .
ARG NEXT_PUBLIC_SIP_WSS_URL=wss://sysinfos.co.uk:7443/sip
ARG NEXT_PUBLIC_SIP_DOMAIN=sysinfos.co.uk
ARG NEXT_PUBLIC_STUN_URL=stun:stun.l.google.com:19302
RUN NEXT_PUBLIC_SIP_WSS_URL=$NEXT_PUBLIC_SIP_WSS_URL NEXT_PUBLIC_SIP_DOMAIN=$NEXT_PUBLIC_SIP_DOMAIN NEXT_PUBLIC_STUN_URL=$NEXT_PUBLIC_STUN_URL bun run build

FROM node:24-alpine
WORKDIR /app
ENV NODE_ENV=production HOSTNAME=0.0.0.0 PORT=3000
# For another phone system: docker run -e PBX_API_URL=https://<pbx>/app/yeyofone/api.php
COPY --from=build /app/.next/standalone ./
COPY --from=build /app/.next/static ./.next/static
COPY --from=build /app/public ./public
USER node
EXPOSE 3000
CMD ["node", "server.js"]
