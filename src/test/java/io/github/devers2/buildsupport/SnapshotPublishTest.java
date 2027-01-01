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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

/**
 * Publishes to a local stand-in for the remote repositories: where a snapshot and a release go, and what is stopped.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * 원격 저장소를 흉내 낸 로컬 서버에 올려, 스냅샷과 정식 버전이 각각 어디로 가고 무엇이 막히는지 확인합니다.
 */
class SnapshotPublishTest {

    private static final String CENTRAL = "publishMavenJavaPublicationToCentralPortalRepository";
    private static final String PACKAGES = "publishMavenJavaPublicationToS2-packagesRepository";

    @TempDir
    Path dir;
    private HttpServer server;
    /** 저장소에 있는 파일 (경로 → 내용) */
    private final Map<String, byte[]> stored = new ConcurrentHashMap<>();
    /** 올라온 차례대로의 경로 */
    private final List<String> uploads = new CopyOnWriteArrayList<>();
    private final AtomicInteger requests = new AtomicInteger();
    private TestProjects projects;
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        String authorization = "Basic " + Base64.getEncoder().encodeToString("user:secret".getBytes(StandardCharsets.UTF_8));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            byte[] sent = exchange.getRequestBody().readAllBytes();
            byte[] answer = new byte[0];
            int status;
            if (!authorization.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"test\"");
                status = 401;
            } else if (exchange.getRequestMethod().equals("GET") || exchange.getRequestMethod().equals("HEAD")) {
                answer = stored.getOrDefault(path, answer);
                status = stored.containsKey(path) ? 200 : 404;
            } else {
                stored.put(path, sent);
                uploads.add(path);
                status = 201;
            }
            boolean body = answer.length > 0 && !exchange.getRequestMethod().equals("HEAD");
            exchange.sendResponseHeaders(status, body ? answer.length : -1);
            if (body) {
                exchange.getResponseBody().write(answer);
            }
            exchange.close();
        });
        server.start();

        projects = new TestProjects(dir);
        projects.library("impl", "1.0", "a.b.Foo");
        projects.library("impl", "2.0-SNAPSHOT", "a.b.Foo");
        project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        write(project.resolve(".gitignore"), "build/\n.gradle/\n");
        write(project.resolve("src/main/java/demo/X.java"), "package demo; /** X */ public class X {}");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    /** {@code settings} 는 배포 설정보다 먼저 실행되는 build.gradle 내용. 저장소 주소만 시험 서버로 바꾼다 */
    private void version(String version, String settings) throws Exception {
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        write(project.resolve("build.gradle"), projects.script("id 'maven-publish'\nid 'signing'", """
                version = '%1$s'
                %2$s
                class FakeSignatory extends org.gradle.plugins.signing.signatory.SignatorySupport {
                    String getName() { 'fake' }
                    String getKeyId() { '00000000' }
                    void sign(InputStream input, OutputStream output) { output << 'signature' }
                }
                if (!version.endsWith('-SNAPSHOT')) { // 스냅샷은 서명 키 없이 올라가야 한다
                    signing.signatories = [
                        configure: { settings, closure -> }, getDefaultSignatory: { p -> new FakeSignatory() },
                        getSignatory: { name -> new FakeSignatory() }
                    ] as org.gradle.plugins.signing.signatory.SignatoryProvider
                }
                %3$s.configureLibraryPublishing(project, 'demo', 'd', 'https://github.com/o/r')
                %3$s.configureGitHubPackagesRepository(project, 'o', 'r')
                publishing.repositories.named('CentralPortal') {
                    println 'CENTRAL=' + url
                    url = '%4$s' + (url.toString().contains('/maven-snapshots/') ? '/snapshots' : '/release')
                    allowInsecureProtocol = true
                }
                publishing.repositories.named('s2-packages') {
                    url = '%4$s/packages'; allowInsecureProtocol = true
                }
                """.formatted(version, settings, UTILS, base)));
    }

    private static String[] to(String task) {
        return new String[] { task, "-PcentralUsername='user'", "-PcentralPassword=secret", "-Pgpr.user=user", "-Pgpr.key=secret" };
    }

    private String refused(String task) {
        uploads.clear();
        String output = gradle(project, to(task)).buildAndFail().getOutput();
        assertEquals(List.of(), uploads, "막힌 배포는 아무것도 올리지 않는다");
        return output;
    }

    private long uploaded(String prefix, String suffix) {
        return uploads.stream().filter(path -> path.startsWith(prefix) && path.endsWith(suffix)).count();
    }

    private void git(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-c", "user.name=t", "-c", "user.email=t@example.com", "-c",
                "core.hooksPath=/dev/null", "-c", "commit.gpgsign=false"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).directory(project.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
    }

    @Test
    @DisplayName("스냅샷은 서명 없이 스냅샷 저장소로 가고, 같은 번호로 다시 올라간다. README 에는 정식 번호만 적힌다")
    void snapshotsOverwriteThemselves() throws Exception {
        write(project.resolve("gradle/libs.versions.toml"), """
                [versions]
                lib = "2.0"
                tool = "3.0-SNAPSHOT"
                [libraries]
                lib = { group = "io.github.devers2", name = "lib", version.ref = "lib" }
                [plugins]
                tool = { id = "io.github.devers2.tool", version.ref = "tool" }
                """);
        Path readme = write(project.resolve("README.md"), """
                implementation 'io.github.devers2:demo:1.0'
                implementation 'io.github.devers2:lib:1.0'
                id("io.github.devers2.tool") version "2.9"
                """);
        version("1.1-SNAPSHOT", "");

        String output = run(project, to(CENTRAL)).getOutput();
        assertTrue(output.contains("CENTRAL=https://central.sonatype.com/repository/maven-snapshots/"), output);
        assertFalse(output.contains("secret"), "비밀번호는 로그에 남지 않음");
        String folder = "/snapshots/demo/demo/1.1-SNAPSHOT/";
        for (String suffix : List.of("-1.jar", "-1-sources.jar", "-1-javadoc.jar", "-1.pom")) {
            assertEquals(1, uploaded(folder + "demo-1.1-", suffix), suffix + " 없음: " + uploads);
        }
        assertEquals(0, uploaded("", ".asc"));
        assertEquals(0, uploaded("/release", ""));

        run(project, to(CENTRAL));
        assertEquals(1, uploaded(folder + "demo-1.1-", "-2.jar"), uploads.toString());
        assertTrue(new String(stored.get(folder + "maven-metadata.xml"), StandardCharsets.UTF_8).contains("<buildNumber>2</buildNumber>"));
        assertEquals(List.of("implementation 'io.github.devers2:demo:1.0'", "implementation 'io.github.devers2:lib:2.0'",
                "id(\"io.github.devers2.tool\") version \"2.9\""), Files.readString(readme).lines().limit(3).toList());

        version("1.1", "");
        output = run(project, to(CENTRAL)).getOutput();
        assertTrue(output.contains("CENTRAL=https://central.sonatype.com/api/v1/publisher/upload"), output);
        assertEquals(1, uploaded("/release", ""), "정식 버전은 번들 하나로 올린다");
        assertEquals("implementation 'io.github.devers2:demo:1.1'", Files.readString(readme).lines().findFirst().orElseThrow());
    }

    @Test
    @DisplayName("인증 정보가 없으면 스냅샷 배포도 실패한다")
    void snapshotsNeedCredentials() throws Exception {
        version("1.1-SNAPSHOT", "");
        String output = gradle(project, CENTRAL, "-PcentralUsername=", "-PcentralPassword=").buildAndFail().getOutput();
        assertTrue(output.contains("centralUsername, centralPassword"), output);
        assertEquals(0, requests.get());
    }

    @Test
    @DisplayName("GitHub Packages 에서도 스냅샷은 건너뛰지 않고 다시 올리고, 정식 번호는 한 번만 올린다")
    void gitHubPackagesSkipsOnlyReleases() throws Exception {
        version("1.1-SNAPSHOT", "");
        // 저장소가 시각이 붙지 않은 이름에도 있다고 답하는 경우
        for (String file : List.of(".pom", ".jar", "-javadoc.jar", "-sources.jar")) {
            stored.put("/packages/demo/demo/1.1-SNAPSHOT/demo-1.1-SNAPSHOT" + file, new byte[] { 1 });
        }
        run(project, to(PACKAGES));
        assertEquals(1, uploaded("/packages/demo/demo/1.1-SNAPSHOT/", "-1.jar"), uploads.toString());

        version("1.1", "");
        run(project, to(PACKAGES));
        run(project, to(PACKAGES));
        assertEquals(1, uploaded("/packages/demo/demo/1.1/", "demo-1.1.jar"), uploads.toString());
    }

    @Test
    @DisplayName("브랜치를 정하면 스냅샷은 develop, 정식 번호는 커밋을 마친 main 에서만 올라간다")
    void versionsArePublishedFromTheirBranch() throws Exception {
        String branches = """
                ext.snapshotBranch = 'develop'
                ext.releaseBranch = 'main'
                publishing.repositories.maven { name = 'out'; url = layout.buildDirectory.dir('out') }
                """;
        git("init", "-q", "-b", "develop");
        version("1.1-SNAPSHOT", branches);
        git("add", "-A");
        git("commit", "-q", "-m", "snapshot");
        run(project, to(CENTRAL));
        assertEquals(1, uploaded("/snapshots/demo/demo/1.1-SNAPSHOT/", "-1.jar"));
        git("checkout", "-q", "-b", "main");
        assertTrue(refused(CENTRAL).contains("'develop'"));

        git("checkout", "-q", "develop");
        version("1.1", branches);
        git("commit", "-q", "-a", "-m", "release");
        assertTrue(refused(CENTRAL).contains("'main'"));
        assertTrue(refused(PACKAGES).contains("'main'"));
        run(project, "publishMavenJavaPublicationToOutRepository"); // 내 PC 의 폴더에는 어디서나 올릴 수 있다
        git("checkout", "-q", "main");
        git("merge", "-q", "--ff-only", "develop");
        write(project.resolve("src/main/java/demo/Y.java"), "package demo; /** Y */ public class Y {}");
        assertTrue(refused(CENTRAL).contains("src/main/java/demo/Y.java"));
        git("add", "-A");
        git("commit", "-q", "-m", "y");
        run(project, to(CENTRAL));
        assertEquals(List.of("/release"), uploads);
    }

    @Test
    @DisplayName("스냅샷에 의존하는 정식 번호는 올리지 않는다")
    void releasesDoNotDependOnSnapshots() throws Exception {
        String dependency = "dependencies { implementation 'test:impl:2.0-SNAPSHOT' }";
        version("1.1", dependency);
        assertTrue(refused(CENTRAL).contains("test:impl:2.0-SNAPSHOT"));
        assertTrue(refused(PACKAGES).contains("test:impl:2.0-SNAPSHOT"));
        // 선택 기능의 의존성도 POM 에 적힌다
        version("1.1", "java { registerFeature('extra') { usingSourceSet(sourceSets.main) } }\n"
                + "dependencies { extraImplementation 'test:impl:2.0-SNAPSHOT' }");
        assertTrue(refused(CENTRAL).contains("test:impl:2.0-SNAPSHOT"));

        version("1.1-SNAPSHOT", dependency);
        run(project, to(CENTRAL));
        assertEquals(1, uploaded("/snapshots/", "-1.jar"));
        // 시험에만 쓰는 스냅샷은 POM 에 적히지 않는다
        version("1.1", "dependencies { testImplementation 'test:impl:2.0-SNAPSHOT' }");
        run(project, to(CENTRAL));
        assertEquals(1, uploaded("/release", ""));
    }
}
