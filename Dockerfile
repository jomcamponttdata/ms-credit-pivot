FROM eclipse-temurin:17-jre-alpine AS runtime

RUN addgroup -S banking && adduser -S banking -G banking
WORKDIR /app

ARG JAR_FILE=target/*.jar
COPY ${JAR_FILE} app.jar
RUN chown -R banking:banking /app

USER banking
EXPOSE 8083
ENV JAVA_OPTS=""

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
