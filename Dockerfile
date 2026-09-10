FROM amazoncorretto:21
ENV TZ=Asia/Seoul
COPY build/libs/app.jar /app.jar
ENTRYPOINT ["java", "-jar", "/app.jar"]
