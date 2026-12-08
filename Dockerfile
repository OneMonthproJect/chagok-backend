# syntax=docker/dockerfile:1
# =====================================================================
# 차곡 백엔드 이미지 (#298) — 선택 사용. 팀원 개발 환경(bootRun·build·dbTest)은 Docker 없이 그대로다.
#   빌드:  docker build -t chagok-backend:study .
#   실행:  docker run --rm -p 8080:8080 --env-file <값 파일> chagok-backend:study
#          (DB_URL·DB_USERNAME·DB_PASSWORD·JWT_SECRET 필수. 값은 이미지에 넣지 않고 실행할 때만 넣는다)
#   운영:  위 명령에 -e SPRING_PROFILES_ACTIVE=prod 를 더한다(HSTS·API 문서 차단, application-prod.yaml). 이미지에는 프로필 기본값을 두지 않는다
#          — 빠뜨리면 기본 프로필로 뜬다(README 「운영 실행」, M4 통합 검증 OPS-3)
# - 2단계: JDK로 빌드 → JRE만 있는 작은 이미지로 실행. 테스트는 CI가 돌리므로 여기서는 건너뛴다
# - 층 나누기(Spring Boot layertools): 의존성 층은 코드만 바뀌면 다시 쓰여 재빌드·전송이 빠르다
# - 관리자(root)가 아닌 사용자로 실행, /actuator/health로 상태 확인(SecurityConfig에서 공개)
# =====================================================================

FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /src
# 의존성 층: 빌드 설정이 그대로면 이 층은 캐시를 쓴다
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --no-daemon -q dependencies > /dev/null
COPY src src
RUN ./gradlew --no-daemon -q bootJar \
 && java -Djarmode=tools -jar build/libs/chagok-backend-0.0.1-SNAPSHOT.jar extract --layers --launcher --destination /layers

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S chagok && adduser -S -G chagok chagok
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER chagok
EXPOSE 8080
# 컨테이너 메모리 한도에 맞춰 힙을 잡는다. 시간대는 앱이 Asia/Seoul Clock을 쓰므로 JVM 기본값(UTC)에 의존하지 않는다(tzTest)
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
HEALTHCHECK --interval=15s --timeout=3s --start-period=60s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health | grep -q '"UP"' || exit 1
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
