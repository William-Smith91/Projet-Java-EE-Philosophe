# Étape 1 : compilation. Les dépendances sont téléchargées dans une couche à part, réutilisée tant que pom.xml ne change pas.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

# Étape 2 : image d'exécution, JRE seul, utilisateur non root.
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 philosophe
COPY --from=build /build/target/*.jar app.jar
USER 10001
EXPOSE 8301
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
