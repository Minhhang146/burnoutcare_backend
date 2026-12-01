FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B dependency:copy-dependencies -DoutputDirectory=/app/lib -DincludeScope=runtime
COPY Backend/ Backend/
RUN mkdir -p classes && javac -encoding UTF-8 -cp 'lib/*' -d classes Backend/BurnoutServer.java
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/lib/ lib/
COPY --from=build /app/classes/ classes/
COPY model/ model/
ENV HOST=0.0.0.0
ENV PORT=10000
EXPOSE 10000
CMD ["java","-Djava.awt.headless=true","-cp","classes:lib/*","BurnoutServer"]
