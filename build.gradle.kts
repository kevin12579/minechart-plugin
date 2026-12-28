// 마인차트 플러그인. 백엔드와 코드 의존이 없다(HTTP API 만) — 이 폴더만 떼어 공개 저장소로 낼 수 있다.
plugins {
    java
}

group = "kr.minechart"
version = "1.0.1"

repositories {
    mavenCentral()
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/")
}

dependencies {
    // 가장 낮은 지원 버전의 API 로 컴파일한다. 서버가 주는 것이라 jar 에 넣지 않는다(Gson 도 여기에 딸려 온다).
    // 보티파이어는 의존에 넣지 않고 리플렉션으로 듣는다 — NuVotifier · VotifierPlus 어느 쪽이든 동작하게.
    compileOnly("org.spigotmc:spigot-api:1.13.2-R0.1-SNAPSHOT") {
        // 1.13 시절 스냅샷이 저장소에서 사라졌다. 채팅 컴포넌트 API 는 쓰지 않는다.
        exclude(group = "net.md-5", module = "bungeecord-chat")
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(8) // 1.13 ~ 1.16 서버는 Java 8 로 돈다
    options.compilerArgs.add("-Xlint:-options")
}

tasks.processResources {
    filteringCharset = "UTF-8"
    inputs.property("version", project.version) // 없으면 버전만 바꿨을 때 plugin.yml 을 다시 만들지 않는다
    filesMatching("plugin.yml") { expand("version" to project.version) }
}

tasks.jar {
    archiveBaseName.set("Minechart")
}
