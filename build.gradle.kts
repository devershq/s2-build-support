/**
 * S2BuildSupport Plugin
 *
 * Copyright 2020 - 2026 devers2 (이승수, Daejeon, Korea)
 * Contact: eseungsu.dev@gmail.com
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * For more information, please see the LICENSE file in the root directory.
 */

import org.gradle.api.publish.maven.tasks.PublishToMavenRepository
import org.gradle.plugins.signing.Sign
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/*
 * [Version Catalog]
 * 의존성 및 플러그인 버전은 'gradle/libs.versions.toml' 파일에서 통합 관리
 * 별도 설정 없이 Gradle이 기본 경로(gradle/libs.versions.toml)를 자동으로 인식하여 'libs' 접근자로 제공
 */
plugins {
    `java-gradle-plugin`
    `maven-publish`
    signing
}

group = project.property("group").toString()
version = project.property("version").toString()

/**
 * 의존성 저장소 — Maven Central 을 먼저 찾고, 없을 때만 GitHub Packages(devershq/packages)에서 찾는다.
 * s2-core 처럼 Central 에 올리기 전 버전을 GitHub Packages 에만 올려 둔 경우에도 받게 하기 위함.
 * Central 이 먼저라 Central 에 있는 버전은 토큰 없이 받는다(인증 실패는 다음 저장소로 넘어가지 않고 빌드를 멈추므로 순서가 중요).
 * 인증: gpr.user / gpr.key(read:packages) 또는 환경 변수 GITHUB_ACTOR / GITHUB_TOKEN(CI). devers2 묶음만 여기서 찾는다.
 * CI 는 GITHUB_TOKEN 에 비밀값 PACKAGES_READ_TOKEN(classic, read:packages 만)을 넣는다 — Actions 기본 GITHUB_TOKEN 은
 * 다른 저장소(devershq/packages)의 Maven 패키지를 읽지 못한다. 공개 저장소는 조직 비밀값, 비공개 저장소는 저장소 비밀값.
 */
fun RepositoryHandler.s2DependencyRepositories() {
    mavenCentral()
    // 스냅샷(-SNAPSHOT)은 Central 의 따로 있는 저장소에서 받는다 (토큰 없음, 90일 뒤 지워짐)
    maven("https://central.sonatype.com/repository/maven-snapshots/") {
        mavenContent {
            snapshotsOnly()
            includeGroupByRegex("io\\.github\\.devers2(\\..+)?")
        }
    }
    maven("https://maven.pkg.github.com/devershq/packages") {
        name = "s2Packages"
        credentials {
            username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GITHUB_ACTOR")).orNull
            password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GITHUB_TOKEN")).orNull
        }
        content { includeGroupByRegex("io\\.github\\.devers2(\\..+)?") }
    }
}

repositories {
    s2DependencyRepositories()
    gradlePluginPortal()
}

java {
    /**
     * [Java Toolchain]
     * 빌드 실행 환경(JAVA_HOME)과 프로젝트 컴파일 환경을 분리하는 현대적인 방식
     */
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
    // Maven Central 필수 요건: 소스 및 자바독 JAR 생성
    // [의도된 예외] 다른 s2-* 프로젝트는 S2BuildUtils.determineSourceJarStatus()로 조건부 생성하지만,
    // 이 프로젝트는 자기 자신을 빌드하는 중이라 아직 컴파일된 S2BuildUtils를 여기서 참조할 수 없다
    // (Central Portal Zip 번들링 중복과 동일한 부트스트래핑 문제). 이 프로젝트는 CentralPortal로
    // 배포되므로 무조건 생성이 오히려 안전하다 (건너뛰면 Central 검증에서 배포 자체가 거부됨).
    withSourcesJar()
    withJavadocJar()
}

/** 같은 번호로 다시 올릴 수 있는 개발 중 버전인지 — PublishRules.isSnapshot 과 같다 */
val isSnapshot = version.toString().endsWith("-SNAPSHOT")

/** 공백·따옴표를 뺀 인증 값 (사용자 실수 방지) — S2BuildUtils.centralCredential 과 같다 */
fun centralCredential(name: String) = findProperty(name)?.toString()?.trim()?.replace("\"", "")?.replace("'", "")

// GPG 서명 설정 (Maven Central 필수)
// Central 로 올릴 때만 필수 — GitHub Packages 는 서명 키 없이도 올린다(키가 있으면 함께 서명). S2BuildUtils.configurePublishSigning 과 같다
// 스냅샷은 Central 의 스냅샷 저장소도 서명을 요구하지 않는다
signing {
    setRequired({
        !isSnapshot && gradle.taskGraph.allTasks.any { it is PublishToMavenRepository && it.repository?.name == "CentralPortal" }
    })
    sign(publishing.publications)
}

dependencies {
    implementation(gradleApi())
    implementation(libs.shadow.gradle.plugin)

    testImplementation(gradleTestKit())
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.junit.jupiter.params)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    // -Ps2.testJavaVersion=25 이면 컴파일(툴체인 JDK 17)은 그대로 두고 시험만(TestKit 이 띄우는 Gradle 포함) 그 JDK 에서 실행한다
    providers.gradleProperty("s2.testJavaVersion").orNull?.let { testJavaVersion ->
        javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(testJavaVersion) }
        // CI 가 이 줄로 시험 JDK 를 확인한다
        doFirst { logger.lifecycle("[s2.testJavaVersion] Test JDK: ${javaLauncher.get().metadata.languageVersion}") }
    }
}

/*
 * [JAR 패키징 설정]
 * JAR 파일 루트에 README.md와 LICENSE 파일을 포함한다.
 */
tasks.jar {
    from(".") {
        include("README.md")
        include("README.ko.md")
        include("LICENSE")
    }
}


/*
 * [Gradle 플러그인 배포 - Maven Central·GitHub Packages]
 *
 * 대상을 골라서 실행한다(되돌릴 수 없는 Central 배포가 섞이지 않도록 그냥 publish 는 막는다 — 맨 아래):
 *   ./gradlew publishToGitHubPackages    GitHub Packages(devershq/packages, 비공개 — 지울 수 있음). 인증: gpr.user / gpr.key(write:packages)
 *   ./gradlew publishToMavenCentral      Maven Central (Central Portal 업로드 후 포털에서 수동 배포 승인)
 *   ./gradlew publish -PpublishAll=true  두 곳 모두 (정말 필요할 때만)
 * 스냅샷(-SNAPSHOT)은 develop 에서만, 정식 번호는 main 에서만 올라간다. 스냅샷은 같은 번호를 덮어쓰며, Central 에도 포털 승인 없이 바로 올라간다.
 * GitHub Packages 에서 받으려면 쓰는 쪽 pluginManagement.repositories 에 https://maven.pkg.github.com/devershq/packages(인증)를 더한다.
 *
 * [사용 방법]
 *
 * 1. settings.gradle.kts에 저장소 추가:
 *    pluginManagement {
 *        repositories {
 *            gradlePluginPortal()
 *            mavenCentral() // 중앙 저장소에서 플러그인을 찾도록 추가
 *        }
 *    }
 *
 * 2. build.gradle.kts에 플러그인 적용:
 *    plugins {
 *        id("io.github.devers2.buildsupport") version "1.0.2"
 *    }
 */
gradlePlugin {
    plugins {
        create("s2BuildSupportPlugin") {
            id = "io.github.devers2.buildsupport"
            implementationClass = "io.github.devers2.buildsupport.S2BuildSupportPlugin"
            displayName = "S2 Build Support"
            description = "Shared build conventions and publishing helpers for S2 projects"
        }
    }
}

publishing {
    publications {
        // 모든 출판물에 공통적으로 POM 메타데이터를 적용 (Central Portal 필수)
        withType<MavenPublication>().configureEach {
            pom {
                name = project.name
                description = "S2 Build Support - Gradle plugin with shared build conventions and publishing helpers for S2 projects"
                url = "https://github.com/devershq/s2-build-support"
                licenses {
                    license {
                        name = "The Apache License, Version 2.0"
                        url = "http://www.apache.org/licenses/LICENSE-2.0.txt"
                    }
                }
                developers {
                    developer {
                        id = "devers2"
                        name = "이승수"
                        email = "eseungsu.dev@gmail.com"
                        organization = "devers2"
                        organizationUrl = "https://github.com/devershq"
                    }
                }
                scm {
                    connection = "scm:git:git://github.com/devershq/s2-build-support.git"
                    developerConnection = "scm:git:ssh://github.com/devershq/s2-build-support.git"
                    url = "https://github.com/devershq/s2-build-support"
                }
            }
        }
    }
    repositories {
        // GitHub Packages(devershq/packages — s2-util·s2-kit 과 같은 공용 비공개 저장소)
        // 이름은 S2BuildUtils.configureGitHubPackagesRepository 와 같게 "s2-packages"
        maven {
            name = "s2-packages"
            url = uri("https://maven.pkg.github.com/devershq/packages")
            credentials {
                username = project.findProperty("gpr.user")?.toString() ?: System.getenv("GITHUB_ACTOR")
                password = project.findProperty("gpr.key")?.toString() ?: System.getenv("GITHUB_TOKEN")
            }
        }
        // Central Portal 배포 설정
        maven {
            name = "CentralPortal"
            // Central Portal Zip Bundle Upload API (v1)
            // publishingType → AUTOMATIC : 자동 배포, USER_MANAGED : 사용자 관리 배포 (수동 승인/배포 필요 시)
            url = uri(
                if (isSnapshot) "https://central.sonatype.com/repository/maven-snapshots/"
                else "https://central.sonatype.com/api/v1/publisher/upload?publishingType=USER_MANAGED"
            )
            credentials {
                username = centralCredential("centralUsername")
                password = centralCredential("centralPassword")
            }
        }
    }
}

/**
 * [Central Portal Publication Hack]
 * The Central Portal API (v1) requires a Zip bundle for uploads and does not support
 * individual PUT requests (which results in 404 Not Found).
 * This block hijacks the default publishing task to create and upload a Zip bundle instead.
 *
 * ⚠️ [Intentional duplication / 의도된 중복]
 * This is a Kotlin-DSL twin of `S2BuildUtils.configureCentralPortalPublishing()`
 * (src/main/java/io/github/devers2/buildsupport/CentralPortalPublisher.java). Every other S2 project
 * reuses that Java method via `S2BuildUtils.configureProject(project)`, but this project
 * (s2-build-support) cannot apply its own plugin to itself while it is still being built
 * (the compiled classes don't exist yet on the build script classpath) — a bootstrapping
 * chicken-and-egg problem. So this block re-implements the same bundling logic inline.
 * If you fix a bug or add a safety check in `configureCentralPortalPublishing()`, please
 * port the same change here (and vice versa) to avoid behavioral drift between the two.
 */
afterEvaluate {
    tasks.withType<PublishToMavenRepository>().configureEach {
        if (repository?.name != "CentralPortal") return@configureEach

        // 스냅샷 저장소는 보통의 Maven 저장소라 Gradle 이 그대로 올린다 (번들·서명·승인 없음)
        if (isSnapshot) {
            doFirst {
                if (centralCredential("centralUsername").isNullOrBlank() || centralCredential("centralPassword").isNullOrBlank()) {
                    throw GradleException(
                        "인증 정보(centralUsername, centralPassword)가 없어 스냅샷을 올리지 못했습니다 | " +
                            "No credentials (centralUsername, centralPassword); the snapshot was not uploaded"
                    )
                }
            }
            return@configureEach
        }

        // 1. Clear default actions to prevent individual file PUTs (404 error)
        actions.clear()

        // 2. Ensure signing tasks for this publication are executed before upload
        val publication = this.publication
        dependsOn(tasks.withType<Sign>())

        // 실행 시점이 아닌 구성 시점에 값을 확보한다. (Kotlin DSL에서의 지연 평가 회피)
        val centralUploadUrl = repository!!.url.toString()
        val buildDirFile = project.layout.buildDirectory.asFile.get()
        val centralUser = centralCredential("centralUsername")
        val centralPass = centralCredential("centralPassword")

        doLast {
            val isKo = Locale.getDefault().language == "ko"
            // 한국어 로케일이면 첫 번째 메시지, 그 외에는 두 번째 메시지를 출력한다.
            fun say(ko: String, en: String) = println(if (isKo) ko else en)

            val pubName = publication.name
            say(
                "🚀 [중앙 포털] Zip 번들 업로드를 시작합니다 [$pubName]...",
                "🚀 [Central Portal] Starting Zip bundle upload [$pubName]..."
            )

            val bundleDir = File(buildDirFile, "distributions/central-bundle/$pubName")
            if (bundleDir.exists()) bundleDir.deleteRecursively()
            bundleDir.mkdirs()

            val pubVersion = publication.version
            val pubArtifactId = publication.artifactId
            val pubGroupId = publication.groupId

            // A publish that uploads nothing must fail, not look successful | 아무것도 올리지 않은 배포는 성공으로 보이지 않게 실패
            fun fail(ko: String, en: String): Nothing = throw GradleException(if (isKo) ko else en)

            // 1)~2) CentralPortalPublisher.centralBundleFiles()와 동일: Publication 에 등록된 아티팩트와 POM 만 각 서명과 함께 담는다.
            // (libs 폴더를 이름으로 훑으면 빠진 아티팩트를 알아채지 못하고, 상관없는 파일이 섞일 수 있음)
            val baseName = "$pubArtifactId-$pubVersion"
            val filesToBundle = mutableListOf<File>()
            val missing = mutableListOf<String>()
            fun bundleWithSignature(file: File, name: String) {
                val signature = File(file.path + ".asc")
                when {
                    !file.isFile -> missing += name
                    !signature.isFile -> missing += "$name.asc"
                    else -> {
                        val target = File(bundleDir, name)
                        val targetSignature = File(bundleDir, "$name.asc")
                        Files.copy(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        Files.copy(signature.toPath(), targetSignature.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        filesToBundle += target
                        filesToBundle += targetSignature
                    }
                }
            }
            publication.artifacts.forEach { artifact ->
                val classifier = artifact.classifier
                val name = baseName + (if (classifier.isNullOrBlank()) "" else "-$classifier") + "." + artifact.extension
                bundleWithSignature(artifact.file, name)
            }
            bundleWithSignature(File(buildDirFile, "publications/$pubName/pom-default.xml"), "$baseName.pom")

            if (missing.isNotEmpty()) {
                fail(
                    "❌ [중앙 포털] 파일 또는 서명(.asc)이 없습니다 (Maven Central 은 모든 파일에 서명이 필요): $missing",
                    "❌ [Central Portal] Missing files or signatures (.asc); Maven Central requires every file to be signed: $missing"
                )
            }

            // 3) Create Checksums
            val authenticatedFiles = filesToBundle.toMutableList()
            filesToBundle.filter { !it.name.endsWith(".asc") }.forEach { f ->
                // Generate MD5 & SHA1 (Recommended/Required for Maven Central layout)
                val content = f.readBytes()
                mapOf("MD5" to 32, "SHA-1" to 40).forEach { (algo, len) ->
                    val digest = MessageDigest.getInstance(algo)
                    val hash = String.format("%0${len}x", BigInteger(1, digest.digest(content)))
                    val hashFile = File(bundleDir, "${f.name}.${algo.lowercase().replace("-", "")}")
                    hashFile.writeText(hash)
                    authenticatedFiles += hashFile
                }
            }

            // 4) Create Zip Bundle
            val bundleFileName = "$pubArtifactId-$pubVersion.zip"
            val zipFile = File(buildDirFile, "distributions/$bundleFileName")
            zipFile.parentFile.mkdirs()

            val groupPath = pubGroupId.replace('.', '/')
            val mavenPathPrefix = "$groupPath/$pubArtifactId/$pubVersion/"

            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                authenticatedFiles.distinctBy { it.absolutePath }.forEach { file ->
                    zos.putNextEntry(ZipEntry(mavenPathPrefix + file.name))
                    zos.write(file.readBytes())
                    zos.closeEntry()
                }
            }
            say(
                "📦 [중앙 포털] Zip 번들 생성 완료: ${zipFile.absolutePath}",
                "📦 [Central Portal] Zip bundle created: ${zipFile.absolutePath}"
            )

            // 5) Upload
            if (centralUser.isNullOrEmpty() || centralPass.isNullOrEmpty()) {
                fail(
                    "❌ [중앙 포털] 인증 정보(centralUsername, centralPassword)가 없어 업로드하지 못했습니다. Zip 번들: ${zipFile.absolutePath}",
                    "❌ [Central Portal] No credentials (centralUsername, centralPassword); nothing was uploaded. Zip bundle: ${zipFile.absolutePath}"
                )
            }

            val boundary = "Boundary-" + System.currentTimeMillis()
            val client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1) // S2BuildUtils 와 동일
                .connectTimeout(Duration.ofSeconds(60))
                .build()

            // Construct multipart body
            val header = "--$boundary\r\n" +
                    "Content-Disposition: form-data; name=\"bundle\"; filename=\"$bundleFileName\"\r\n" +
                    "Content-Type: application/zip\r\n\r\n"
            val footer = "\r\n--$boundary--\r\n"

            val baos = ByteArrayOutputStream()
            baos.write(header.toByteArray(StandardCharsets.UTF_8))
            baos.write(zipFile.readBytes())
            baos.write(footer.toByteArray(StandardCharsets.UTF_8))

            val auth = Base64.getEncoder()
                .encodeToString("$centralUser:$centralPass".toByteArray(StandardCharsets.UTF_8))
            val request = HttpRequest.newBuilder()
                .uri(URI.create(centralUploadUrl))
                .timeout(Duration.ofMinutes(10)) // 응답 대기 제한 (connectTimeout 은 연결까지만) — S2BuildUtils 와 동일
                .header("Content-Type", "multipart/form-data; boundary=$boundary")
                .header("Authorization", "Basic $auth")
                .POST(HttpRequest.BodyPublishers.ofByteArray(baos.toByteArray()))
                .build()

            val response = client.send(request, HttpResponse.BodyHandlers.ofString())

            if (response.statusCode() in 200..299) {
                say(
                    "✅ [중앙 포털] 업로드 성공! [$pubName]",
                    "✅ [Central Portal] Upload successful! [$pubName]"
                )
            } else {
                fail(
                    "❌ [중앙 포털] 업로드 실패 (HTTP ${response.statusCode()}): ${response.body()}",
                    "❌ [Central Portal] Upload failed (HTTP ${response.statusCode()}): ${response.body()}"
                )
            }
        }
    }
}

// --------------------------------------------------------------------------------------
// [배포 대상 고르기] — 위 "Gradle 플러그인 배포" 주석 참고 (s2-kit·s2-util 과 같은 방식)
// --------------------------------------------------------------------------------------
val githubPackagesTask = "publishAllPublicationsToS2-packagesRepository"
val centralTask = "publishAllPublicationsToCentralPortalRepository"

tasks.register("publishToGitHubPackages") {
    group = "publishing"
    description = "Publishes to GitHub Packages (devershq/packages) | GitHub Packages(devershq/packages)에 배포"
    dependsOn(githubPackagesTask)
}

tasks.register("publishToMavenCentral") {
    group = "publishing"
    description = "Uploads to the Maven Central Portal | Maven Central Portal 에 업로드"
    dependsOn(centralTask)
}

fun git(vararg arguments: String): String = providers.exec {
    workingDir(projectDir)
    commandLine("git", *arguments)
}.standardOutput.asText.get().trim()

// A bare `publish` would go to both places at once | 그냥 publish 는 두 곳에 동시에 배포되므로 막는다
gradle.taskGraph.whenReady {
    val repos = allTasks.filterIsInstance<PublishToMavenRepository>().mapNotNull { it.repository?.name }.toSet()
    if ("CentralPortal" in repos && "s2-packages" in repos && findProperty("publishAll")?.toString() != "true") {
        throw GradleException(
            "배포 대상을 골라 주세요: ./gradlew publishToGitHubPackages 또는 ./gradlew publishToMavenCentral " +
                "(두 곳 모두: ./gradlew publish -PpublishAll=true) | Choose a target: publishToGitHubPackages or " +
                "publishToMavenCentral (both: publish -PpublishAll=true)"
        )
    }
    // 스냅샷은 develop 에서만, 정식 번호는 커밋을 마친 main 에서만 올린다 — 다른 s2-* 는 PublishRules 가 같은 확인을 한다
    if (repos.isNotEmpty()) {
        val branch = if (isSnapshot) "develop" else "main"
        val current = git("rev-parse", "--abbrev-ref", "HEAD")
        if (current != branch) {
            throw GradleException("$version 은(는) $branch 에서만 올립니다 (지금: $current) | $version is published only from $branch (current: $current)")
        }
        val changes = if (isSnapshot) "" else git("status", "--porcelain")
        if (changes.isNotEmpty()) {
            throw GradleException("커밋하지 않은 변경이 있어 $version 을(를) 올리지 않습니다 | $version is not published because of uncommitted changes:\n$changes")
        }
    }
}
