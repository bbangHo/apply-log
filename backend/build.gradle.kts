plugins {
	java
	id("org.springframework.boot") version "4.2.0"
	id("io.spring.dependency-management") version "1.1.7"
	id("info.solidsoft.pitest") version "1.19.0"
}

group = "io.github.applylog"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springframework.boot:spring-boot-starter-mail") // Gmail IMAP (Jakarta Mail, #10)
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.flywaydb:flyway-database-postgresql")
	runtimeOnly("org.postgresql:postgresql")
	testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter")
	testImplementation("org.testcontainers:testcontainers-postgresql")
	testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
	testImplementation("net.jqwik:jqwik:1.10.2")
	testImplementation("com.icegreen:greenmail:2.1.15") // 테스트용 IMAP 서버 (#10)
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
	useJUnitPlatform()
}

// 뮤테이션 테스트는 느려서 check에 넣지 않는다. 따로 실행: ./gradlew pitest
pitest {
	junit5PluginVersion = "1.2.3"
	// 플러그인이 넣는 junit-platform-launcher 1.x가 Boot 4의 JUnit 6과 충돌해 끈다. 런처는 위 testRuntimeOnly 것을 쓴다.
	addJUnitPlatformLauncher = false
	pitestVersion = "1.30.2"
	targetClasses = setOf("io.github.applylog.progress.*")
	targetTests = setOf("io.github.applylog.progress.*")
}

// 분류 모델 비교 (#4). LLM 서버가 있어야 해서 test·check·CI에 넣지 않는다. 쓰는 법: docs/모델-비교-실행.md
tasks.register<JavaExec>("modelEval") {
	group = "verification"
	description = "평가 메일을 앱과 같은 흐름(규칙 → LLM)으로 분류해 모델별 정확도·시간·확신도를 낸다"
	classpath = sourceSets["test"].runtimeClasspath
	mainClass = "io.github.applylog.mail.ModelEval"
	workingDir = rootDir.parentFile // 경로 인자는 레포 루트 기준
	jvmArgs("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}
