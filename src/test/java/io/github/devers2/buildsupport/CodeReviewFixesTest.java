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
package io.github.devers2.buildsupport;

import static io.github.devers2.buildsupport.TestProjects.*;
import static org.junit.jupiter.api.Assertions.*;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.zip.ZipFile;

import org.gradle.api.GradleException;
import org.gradle.api.JavaVersion;
import org.gradle.api.Project;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.testfixtures.ProjectBuilder;
import org.gradle.testkit.runner.BuildResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

/**
 * Regression tests for the 1.0.2 code review: documentation sync, feature toggles, license files, published POMs.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * 1.0.2 전체 코드 점검에서 고친 사항의 회귀 시험입니다: 문서 동기화, 기능 토글, 라이선스 파일, 배포 POM.
 */
class CodeReviewFixesTest {

    @TempDir
    Path dir;
    private TestProjects projects;

    @BeforeEach
    void setUp() {
        projects = new TestProjects(dir);
    }

    private Project project(String... plugins) {
        Project project = ProjectBuilder.builder().withProjectDir(dir.toFile()).build();
        for (String plugin : plugins) {
            project.getPluginManager().apply(plugin);
        }
        return project;
    }

    private static void ext(Project project, String key, Object value) {
        project.getExtensions().getExtraProperties().set(key, value);
    }

    // ---- 문서 동기화

    @Test
    @DisplayName("버전과 날짜 사이가 공백뿐인 템플릿도 한 번만 바뀌고 날짜가 덧붙지 않는다")
    void versionTemplateSeparatedByABlank() throws Exception {
        Path file = write(dir.resolve("V.md"), "Version 1.0.0 2023-01-01\n");
        for (int i = 0; i < 2; i++) {
            S2BuildUtils.updateVersionInFile(project(), "V.md", "Version {{=version}} {{=release-date}}", "1.1.0");
            assertTrue(Files.readString(file).matches("Version 1\\.1\\.0 \\d{4}-\\d{2}-\\d{2}\n"), Files.readString(file));
        }
    }

    @Test
    @DisplayName("README 의 Kotlin DSL 표기와 test·runtimeOnly 의존성 버전도 동기화한다")
    void readmeInKotlinDslIsSynced() throws Exception {
        Path project = dir.resolve("p");
        Path readme = write(project.resolve("README.md"), """
                id("io.github.devers2.buildsupport") version "0.0.1"
                id 'io.github.devers2.buildsupport' version '0.0.1'
                implementation("io.github.devers2:s2-build-support:0.0.1")
                api 'io.github.devers2:s2-build-support:0.0.1'
                testImplementation 'io.github.devers2:s2-build-support:0.0.1'
                runtimeOnly("io.github.devers2:s2-build-support:0.0.1")
                implementation("com.example:s2-build-support:0.0.1")
                """);
        write(project.resolve("settings.gradle"), "rootProject.name = 's2-build-support'");
        write(project.resolve("build.gradle"), projects.script("", ""));

        run(project, "help");

        List<String> lines = Files.readAllLines(readme);
        assertTrue(lines.subList(0, 6).stream().allMatch(line -> line.contains("1.0") && !line.contains("0.0.1")),
                lines.toString());
        assertTrue(lines.get(6).contains("0.0.1"), "다른 그룹은 그대로");
    }

    @Test
    @DisplayName("compileOnly 의존성이 없어지면 README 안내 내용을 비우고, 다시 생기면 같은 자리에 넣는다")
    void theDependencyGuideFollowsTheDependencies() throws Exception {
        projects.library("impl", "1.0", "a.b.Foo");
        Path project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        Path readme = write(project.resolve("README.md"), "# t\n");
        String with = projects.script("", "dependencies { compileOnly 'test:impl:1.0' }");

        write(project.resolve("build.gradle"), with);
        run(project, "help");
        String guide = Files.readString(readme);
        assertTrue(guide.contains("| `test:impl` | 1.0 |"), guide);

        write(project.resolve("build.gradle"), projects.script("", ""));
        run(project, "help");
        String empty = Files.readString(readme);
        assertFalse(empty.contains("test:impl") || empty.contains("```"), empty);
        run(project, "help");
        assertEquals(empty, Files.readString(readme), "다시 실행해도 그대로");

        write(project.resolve("build.gradle"), with);
        run(project, "help");
        assertEquals(guide, Files.readString(readme));
    }

    @Test
    @DisplayName("선택 의존성은 붙여 넣을 수 있는 선언이 아니라 표로 안내한다 (적힌 버전이 앱의 Spring 버전을 바꾸지 않게)")
    void optionalLibrariesAreListedNotDeclared() throws Exception {
        projects.library("impl", "1.0", "a.b.Foo");
        Path project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        // 이전 버전이 만든 안내가 남아 있는 README
        String old = """
                # t

                [//]: # 'S2_DEPS_INFO_START'

                ```groovy
                dependencies {
                    implementation 'test:impl:0.9'
                }
                ```

                [//]: # 'S2_DEPS_INFO_END'
                """;
        Path english = write(project.resolve("README.md"), old);
        Path korean = write(project.resolve("README.ko.md"), old);
        write(project.resolve("build.gradle"), projects.script("", "dependencies { compileOnly 'test:impl:1.0' }"));

        run(project, "help");

        for (Path readme : List.of(english, korean)) {
            String text = Files.readString(readme);
            assertTrue(text.contains("| `test:impl` | 1.0 |"), text);
            assertFalse(text.contains("implementation") || text.contains("```"), text);
        }
        assertTrue(Files.readString(korean).contains("| 라이브러리 | 빌드에 쓴 버전 |"));
    }

    // ---- 기능 토글

    @Test
    @DisplayName("활성 기능의 공유 소스는 켜지고, 같은 의존성을 여러 configuration 에 넣을 수 있다")
    void sharedSourcesAndDependenciesOfFeatures() throws Exception {
        projects.library("impl", "1.0", "a.b.Foo");
        Path project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        Path sources = project.resolve("src/main/java/demo");
        write(sources.resolve("Shared.java.txt"), "package demo; public class Shared {}");
        write(sources.resolve("OnlyB.java"), "package demo; public class OnlyB {}");
        write(project.resolve("build.gradle"), projects.script("", """
                ext.JAVA_SRC_ROOT = 'src/main/java'
                ext.activeFeatures = ['A']
                ext.dynamicSourceInfoMap = [
                  A: [sources: ['demo/Shared.java'], dependencies: [
                    [configuration: 'compileOnly', group: 'test', name: 'impl', version: '1.0'],
                    [configuration: 'testImplementation', group: 'test', name: 'impl', version: '1.0']]],
                  B: [sources: ['/demo/Shared.java', 'demo/OnlyB.java']]]
                afterEvaluate { afterEvaluate {
                  println 'DEPS ' + ['compileOnly', 'testImplementation'].collect { configurations[it].dependencies*.name }
                } }
                """));

        BuildResult result = run(project, "help");

        assertTrue(result.getOutput().contains("DEPS [[impl], [impl]]"), result.getOutput());
        assertTrue(Files.exists(sources.resolve("Shared.java")), "활성 기능 A 가 쓰는 소스");
        assertTrue(Files.exists(sources.resolve("OnlyB.java.txt")), "비활성 기능 B 만 쓰는 소스");
    }

    @Test
    @DisplayName("기능의 의존성을 추가할 수 없으면(configuration 오타 등) 빠뜨린 채 계속하지 않고 실패한다")
    void anUnknownConfigurationOfAFeatureFails() throws Exception {
        Path project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        write(project.resolve("build.gradle"), projects.script("", """
                ext.activeFeatures = ['A']
                ext.dynamicSourceInfoMap = [A: [dependencies: [
                  [configuration: 'implementatoin', group: 'test', name: 'impl', version: '1.0']]]]
                """));
        String output = gradle(project, "help").buildAndFail().getOutput();
        assertTrue(output.contains("[implementatoin]: test:impl:1.0"), output);
    }

    @Test
    @DisplayName("activeFeatures 가 List 여도 아티팩트 접미사에 반영된다")
    void suffixAcceptsAnyCollection() {
        Project project = project();
        ext(project, "dynamicSourceInfoMap", java.util.Map.of("A", java.util.Map.of("variantId", "fa")));
        ext(project, "activeFeatures", List.of("A"));
        assertEquals("-fa", S2BuildUtils.computeArtifactSuffix(project));
        ext(project, "activeFeatures", Set.of("A"));
        assertEquals("-fa", S2BuildUtils.computeArtifactSuffix(project));
    }

    @Test
    @DisplayName("javaVersion 은 문자열·숫자도 받고, 읽을 수 없는 값이면 실패한다")
    void javaVersionAsTextOrNumber() {
        for (Object value : new Object[] { "11", 11, JavaVersion.VERSION_11 }) {
            Project project = project("java");
            ext(project, "javaVersion", value);
            S2BuildUtils.configureJavaCompatibility(project);
            JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
            assertEquals(JavaVersion.VERSION_11, java.getTargetCompatibility(), value.getClass().getName());
            assertEquals(11, java.getToolchain().getLanguageVersion().get().asInt());
        }
        Project project = project("java");
        ext(project, "javaVersion", "latest");
        assertThrows(GradleException.class, () -> S2BuildUtils.configureJavaCompatibility(project));
    }

    // ---- 파일 모으기

    @Test
    @DisplayName("copyDependencies 는 이름이 ant·kotlin 으로 시작할 뿐인 그룹과 Kotlin 실행 의존성을 빠뜨리지 않는다")
    void copyDependenciesKeepsOrdinaryLibraries() throws Exception {
        String[][] modules = { { "antlr", "antlr" }, { "org.jetbrains.kotlinx", "coroutines" },
                { "org.jetbrains.kotlin", "stdlib" } };
        StringBuilder dependencies = new StringBuilder();
        for (String[] module : modules) {
            Path folder = projects.repo.resolve(module[0].replace('.', '/') + "/" + module[1] + "/1.0");
            write(folder.resolve(module[1] + "-1.0.jar"), "jar");
            write(folder.resolve(module[1] + "-1.0.pom"), "<project><modelVersion>4.0.0</modelVersion><groupId>" + module[0]
                    + "</groupId><artifactId>" + module[1] + "</artifactId><version>1.0</version></project>");
            dependencies.append("implementation '").append(module[0]).append(':').append(module[1]).append(":1.0'\n");
        }
        for (boolean gradlePlugin : new boolean[] { false, true }) {
            Path project = dir.resolve("copy-" + gradlePlugin);
            write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
            write(project.resolve("build.gradle"), projects.script(gradlePlugin ? "id 'java-gradle-plugin'" : "",
                    "dependencies { " + dependencies + " }\n" + UTILS + ".registerCopyDependenciesTask(project)"));
            run(project, "copyDependencies");
            Set<String> expected = gradlePlugin ? Set.of("antlr-1.0.jar", "coroutines-1.0.jar")
                    : Set.of("antlr-1.0.jar", "coroutines-1.0.jar", "stdlib-1.0.jar");
            assertEquals(expected, Set.of(project.resolve("dependencies").toFile().list()));
        }
    }

    @Test
    @DisplayName("서브프로젝트의 distZip 에 JAR 와 같은 라이선스 파일이 들어가고, 거기 없으면 루트에서 찾는다")
    void distributionsCarryTheProjectsLicenses() throws Exception {
        Path root = dir.resolve("multi");
        write(root.resolve("settings.gradle"), "rootProject.name = 'multi'\ninclude 'sub'");
        write(root.resolve("LICENSE"), "ROOT");
        write(root.resolve("licenses/NOTICE"), "ROOT NOTICE");
        write(root.resolve("sub/LICENSE"), "SUB");
        write(root.resolve("sub/build.gradle"), projects.script("id 'java-library-distribution'", """
                ext.activeFeatures = ['L']
                ext.dynamicSourceInfoMap = [L: [licenses: ['LICENSE', 'licenses/NOTICE']]]
                """));

        run(root, ":sub:distZip");

        try (ZipFile zip = new ZipFile(root.resolve("sub/build/distributions/sub-1.0.zip").toFile())) {
            assertEquals("SUB", new String(zip.getInputStream(zip.getEntry("sub-1.0/LICENSE")).readAllBytes()));
            assertNotNull(zip.getEntry("sub-1.0/licenses/NOTICE"));
        }
    }

    @Test
    @DisplayName("동적 NOTICE 는 clean 과 함께 실행해도 JAR 에 들어간다")
    void theNoticeSurvivesClean() throws Exception {
        Path project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        write(project.resolve("licenses/NOTICE"), "N\n");
        write(project.resolve("build/old.txt"), "x");
        write(project.resolve("build.gradle"), projects.script("", """
                def notice = %s.updateNoticeFileWithActiveFeatures(project, file('licenses/NOTICE'))
                ext.activeFeatures = ['L']
                ext.dynamicSourceInfoMap = [L: [licenses: [project.relativePath(notice)]]]
                """.formatted(UTILS)));

        run(project, "clean", "jar");

        assertTrue(entries(project.resolve("build/libs/demo-1.0.jar")).contains("licenses/NOTICE"));
        assertFalse(Files.exists(project.resolve("build/old.txt")), "clean 은 그대로 동작");
    }

    @Test
    @DisplayName("libs 배포가 .Final·.RELEASE·-jre 형식의 버전을 읽는다")
    void dottedAndPlatformVersions() {
        String[][] cases = { { "hibernate-core-5.6.15.Final", "hibernate-core", "5.6.15.Final" },
                { "spring-core-5.0.0.RELEASE", "spring-core", "5.0.0.RELEASE" },
                { "validator-5.0.0.CR2", "validator", "5.0.0.CR2" }, { "guava-33.0.0-jre", "guava", "33.0.0-jre" },
                { "guava-33.0.0-android", "guava", "33.0.0-android" }, { "lib-1.0-RC1", "lib", "1.0-RC1" } };
        for (String[] expected : cases) {
            LibrariesPublisher.VersionInfo version = LibrariesPublisher.extractVersion(expected[0]);
            assertEquals(expected[1], version.baseName);
            assertEquals(expected[2], version.version);
        }
        for (String rejected : List.of("lib-1.0-jdk17", "lib-1.0-RC.1", "lib-1.0-SNAPSHOT1", "lib-1.0-alpha-abc")) {
            assertFalse(LibrariesPublisher.extractVersion(rejected).hasVersion, rejected);
        }
    }

    // ---- 배포

    @Test
    @DisplayName("Shadow 배포 POM: platform 은 BOM 가져오기, 버전 없는 의존성은 해석된 버전, 로컬 프로젝트는 배포 좌표")
    void shadowPomKeepsPlatformsAndVersions() throws Exception {
        projects.library("api", "1.0", "a.api.Bar");
        write(projects.repo.resolve("test/bom/1.0/bom-1.0.pom"), """
                <project><modelVersion>4.0.0</modelVersion>
                <groupId>test</groupId><artifactId>bom</artifactId><version>1.0</version><packaging>pom</packaging>
                <dependencyManagement><dependencies><dependency>
                <groupId>test</groupId><artifactId>api</artifactId><version>1.0</version>
                </dependency></dependencies></dependencyManagement></project>
                """);
        for (String component : new String[] { "", "publishing { publications { mavenJava(MavenPublication) { from components.java } } }\n" }) {
            Path out = Files.createTempDirectory(dir, "out");
            Path root = Files.createTempDirectory(dir, "multi");
            write(root.resolve("settings.gradle"), "rootProject.name = 'multi'\ninclude 'core', 'lib'");
            write(root.resolve("core/build.gradle"),
                    projects.script("id 'maven-publish'", "base { archivesName = 'core-java21' }"));
            write(root.resolve("lib/build.gradle"), projects.script("id 'maven-publish'\nid 'com.gradleup.shadow'",
                    "ext.shadedPackagePrefix = 'x.shaded'\n"
                            + "dependencies { api platform('test:bom:1.0'); api 'test:api'; api project(':core') }\n"
                            + component + publishTo(out)));

            BuildResult result = run(root, ":lib:publishMavenJavaPublicationToOutRepository");

            String pom = Files.readString(out.resolve("demo/lib/1.0/lib-1.0.pom")).replaceAll("\\s+", "");
            assertEquals(2, pom.split("<artifactId>bom</artifactId>").length, "BOM 은 한 번만: " + pom);
            assertTrue(pom.contains("<artifactId>bom</artifactId><version>1.0</version><type>pom</type><scope>import</scope>"), pom);
            assertTrue(pom.contains("<artifactId>api</artifactId><version>1.0</version><scope>compile</scope>"), pom);
            assertTrue(pom.contains("<artifactId>core-java21</artifactId><version>1.0</version>"), pom);
            assertFalse(result.getOutput().contains("reflection"), result.getOutput());
        }
    }

    @Test
    @DisplayName("스마트 배포는 루트의 REPO_BASE_URL 이 아니라 실제로 올릴 리포지토리에서 존재 여부를 확인한다")
    void smartPublishingAsksTheTargetRepository() throws Exception {
        Queue<String> requests = new ConcurrentLinkedQueue<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                    + exchange.getRequestHeaders().containsKey("Authorization"));
            exchange.sendResponseHeaders(200, -1); // 모두 이미 있음
            exchange.close();
        });
        server.start();
        try {
            Path project = dir.resolve("demo");
            write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
            write(project.resolve("build.gradle"), projects.script("id 'maven-publish'", """
                    ext.REPO_BASE_URL = 'http://127.0.0.1:1/wrong'
                    publishing { repositories { maven {
                      name = 's2-packages'; url = 'http://127.0.0.1:%d/right/'; allowInsecureProtocol = true
                      credentials { username = 'u'; password = 'p' }
                    } } }
                    """.formatted(server.getAddress().getPort())));

            BuildResult result = run(project, "publishMavenJavaPublicationToS2-packagesRepository");

            assertTrue(requests.contains("HEAD /right/demo/demo/1.0/demo-1.0.pom true"), requests.toString());
            assertTrue(requests.stream().allMatch(request -> request.startsWith("HEAD")), "이미 있으므로 올리지 않음: " + requests);
            assertTrue(result.getOutput().contains("[SKIP]"), result.getOutput());
        } finally {
            server.stop(0);
        }
    }
}
