FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /app

COPY pom.xml .
COPY src/main/java/com/guarani/pos/customer/service/DnitIndex.java /tmp/DnitIndex.java
RUN mkdir /app/dnit-seed && (java -Xmx64m /tmp/DnitIndex.java /app/dnit-seed || echo "DNIT unavailable: retry at startup")
COPY src ./src

RUN mvn -q -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app

COPY --from=build /app/target/*.jar app.jar
COPY --from=build /app/dnit-seed /app/dnit-seed

ENV SPRING_PROFILES_ACTIVE=prod

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
