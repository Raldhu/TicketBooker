# check=skip=SecretsUsedInArgOrEnv
# TicketBooker in one container: the Ktor server, which also serves the website.
#   docker build --build-arg FIREBASE_PROJECT_ID=... --build-arg FIREBASE_WEB_API_KEY=... -t ticketbooker .
#   docker run -p 8080:8080 -e FIREBASE_PROJECT_ID=... -v ticketbooker:/data ticketbooker

FROM node:24-slim AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY web/ ./
# Both are public: every visitor's browser gets them. Firebase's settings decide who can sign in.
ARG FIREBASE_PROJECT_ID
ARG FIREBASE_WEB_API_KEY
RUN test -n "$FIREBASE_PROJECT_ID" && test -n "$FIREBASE_WEB_API_KEY" \
  || { echo "Set the build arguments FIREBASE_PROJECT_ID and FIREBASE_WEB_API_KEY (see docs/DEPLOY.md)"; exit 1; }
RUN VITE_FIREBASE_PROJECT_ID=$FIREBASE_PROJECT_ID VITE_FIREBASE_API_KEY=$FIREBASE_WEB_API_KEY npm run build \
  && find dist -type f \( -name '*.js' -o -name '*.css' -o -name '*.html' \) -exec gzip -9 -k {} +

FROM eclipse-temurin:17-jdk AS server
WORKDIR /src
COPY gradle/ gradle/
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY shared/ shared/
COPY server/ server/
# Gradle keeps downloads readable for their owner only; the server runs as someone else.
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon -q :server:installDist \
  && chmod -R a+rX server/build/install/server

FROM eclipse-temurin:17-jre
RUN useradd --no-create-home --uid 10001 ticketbooker && mkdir /data /opt/ticketbooker && chown ticketbooker /data /opt/ticketbooker
COPY --from=server /src/server/build/install/server /app
COPY --from=web /web/dist /web
USER ticketbooker
# /data holds the bookings and the key that signs tickets. Without a volume they go when the container does.
VOLUME /data
ENV DB_PATH=/data/bookings.db WEB_DIR=/web REQUIRE_SIGN_IN=true
# Small hosts give a fraction of a processor. Starting the server once here, to save its loaded classes,
# and using only the quick compiler, cut the start on a tenth of a processor from 65 to 26 seconds.
RUN DB_PATH=/tmp/warm-up/bookings.db FIREBASE_PROJECT_ID=warm-up PORT=9999 JAVA_OPTS="-XX:+UseSerialGC -XX:ArchiveClassesAtExit=/opt/ticketbooker/server.jsa" \
  timeout 15 /app/bin/server > /tmp/warm-up.log 2>&1; \
  rm -r /tmp/warm-up && test -s /opt/ticketbooker/server.jsa || { cat /tmp/warm-up.log; exit 1; }
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:SharedArchiveFile=/opt/ticketbooker/server.jsa"
EXPOSE 8080
CMD ["/app/bin/server"]
