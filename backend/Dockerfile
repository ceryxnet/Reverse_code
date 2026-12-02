FROM maven:3.9.11-eclipse-temurin-25 AS build
WORKDIR /workspace
COPY pom.xml pom.xml
COPY . .
RUN mvn -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /workspace/discovery-api/target/discovery-api-*.jar app.jar
EXPOSE 8081
ENTRYPOINT ["java","-Xmx10g","-jar","/app/app.jar"]
