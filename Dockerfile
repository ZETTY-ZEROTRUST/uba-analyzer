FROM eclipse-temurin:21-jre

WORKDIR /app
COPY build/libs/zetty-uba.jar /app/zetty-uba.jar
ENTRYPOINT ["java", "-jar", "/app/zetty-uba.jar"]
