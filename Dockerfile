# Imagen para Render (plan free, 512 MB de RAM).
# Compila con la imagen oficial de Maven: no depende de que mvnw descargue Maven.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
# Usuario sin privilegios; logs/ debe ser suyo porque logback escribe ahi (logging.file.path=logs).
RUN useradd --system --uid 10001 app && mkdir -p /app/logs && chown app /app/logs
COPY --from=build /app/target/*.jar app.jar
USER app
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
EXPOSE 8000
CMD ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
