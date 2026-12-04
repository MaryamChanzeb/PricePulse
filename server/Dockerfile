# Price Pulse server - container image for an online host (Render, Railway, Fly.io, ...).
# Build:  docker build -t price-pulse ./server
# Run:    docker run -p 8080:8080 -e DB_URL=... -e DB_USER=... -e DB_PASSWORD=... -e JWT_SECRET=... \
#                    -e ADMIN_EMAIL=... -e ADMIN_PASSWORD=... -e TRACKER_ALLOWED_LOCAL_HOSTS= price-pulse
# No secret is copied into the image: they all come from environment variables set on the host.

# 1. Build the jar with Maven (tests run here too; a failing test stops the build)
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
# never bundle personal settings, even if the file exists on the computer that builds the image
RUN rm -f src/main/resources/application-local.properties && mvn -B -q package

# 2. Run it on a small Java 17 runtime, as a normal (non-root) user
FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --uid 10001 pricepulse
COPY --from=build /app/target/price-pulse-server-0.1.0.jar app.jar
USER pricepulse
EXPOSE 8080
# small free hosts have about 512 MB of memory
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
