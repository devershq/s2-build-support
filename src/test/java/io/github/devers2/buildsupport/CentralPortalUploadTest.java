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

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

/**
 * Uploads to a local stand-in for the Central Portal: what is sent, and that a refusal fails the build.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * Central Portal 을 흉내 낸 로컬 서버에 올려, 보내는 내용과 거절되면 빌드가 실패하는지 확인합니다.
 */
class CentralPortalUploadTest {

    @TempDir
    Path dir;
    private HttpServer server;
    private final AtomicInteger status = new AtomicInteger(201);
    private final AtomicInteger uploads = new AtomicInteger();
    private final AtomicReference<byte[]> body = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/upload", exchange -> {
            uploads.incrementAndGet();
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(exchange.getRequestBody().readAllBytes());
            byte[] answer = "deployment-1".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();

        TestProjects projects = new TestProjects(dir);
        projects.library("impl", "1.0", "a.b.Foo");
        project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        write(project.resolve("src/main/java/demo/X.java"), "package demo; /** X */ public class X {}");
        // 서명 키 없이 시험하도록 서명 내용만 흉내 낸다
        write(project.resolve("build.gradle"), projects.script("id 'maven-publish'\nid 'signing'", """
                dependencies { implementation 'test:impl:1.0' }
                class FakeSignatory extends org.gradle.plugins.signing.signatory.SignatorySupport {
                    String getName() { 'fake' }
                    String getKeyId() { '00000000' }
                    void sign(InputStream input, OutputStream output) { output << 'signature' }
                }
                signing.signatories = [
                    configure: { settings, closure -> }, getDefaultSignatory: { p -> new FakeSignatory() },
                    getSignatory: { name -> new FakeSignatory() }
                ] as org.gradle.plugins.signing.signatory.SignatoryProvider
                %s.configureLibraryPublishing(project, 'demo', 'd', 'https://github.com/o/r')
                publishing.repositories.named('CentralPortal') {
                    url = 'http://127.0.0.1:%d/upload'; allowInsecureProtocol = true
                }
                """.formatted(UTILS, server.getAddress().getPort())));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private static String[] upload(String task) {
        return new String[] { task, "-PcentralUsername=user", "-PcentralPassword=secret" };
    }

    /** multipart 본문에서 ZIP 을 꺼내 항목 이름을 읽는다 */
    private static List<String> bundled(byte[] body) throws Exception {
        String text = new String(body, StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("name=\"bundle\"; filename=\"demo-1.0.zip\""), text.substring(0, 200));
        byte[] zip = Arrays.copyOfRange(body, text.indexOf("\r\n\r\n") + 4, body.length);
        List<String> names = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                names.add(entry.getName());
            }
        }
        return names;
    }

    @Test
    @DisplayName("JAR·소스·Javadoc·POM 이 서명·체크섬과 함께 Maven 경로로 한 번 올라간다")
    void uploadsTheSignedBundle() throws Exception {
        String output = run(project, upload("publishMavenJavaPublicationToCentralPortalRepository")).getOutput();

        assertEquals(1, uploads.get());
        assertEquals("Basic " + Base64.getEncoder().encodeToString("user:secret".getBytes()), authorization.get());
        List<String> names = bundled(body.get());
        for (String file : List.of("demo-1.0.jar", "demo-1.0-sources.jar", "demo-1.0-javadoc.jar", "demo-1.0.pom")) {
            for (String suffix : List.of("", ".asc", ".md5", ".sha1")) {
                assertTrue(names.contains("demo/demo/1.0/" + file + suffix), file + suffix + " 없음: " + names);
            }
        }
        assertTrue(output.contains("deployment-1"), output);
        assertFalse(output.contains("secret"), "비밀번호는 로그에 남지 않음");
        assertEquals(List.of("META-INF/MANIFEST.MF", "demo/X.class"), entries(project.resolve("build/libs/demo-1.0.jar")));
    }

    @Test
    @DisplayName("서버가 거절하거나 인증 정보가 없으면 빌드가 실패한다")
    void aRefusedUploadFails() throws Exception {
        String task = "publishMavenJavaPublicationToCentralPortalRepository";
        status.set(401);
        assertTrue(gradle(project, upload(task)).buildAndFail().getOutput().contains("HTTP 401"));
        status.set(500);
        assertTrue(gradle(project, upload(task)).buildAndFail().getOutput().contains("HTTP 500"));

        uploads.set(0);
        gradle(project, task, "-PcentralUsername=", "-PcentralPassword=").buildAndFail();
        assertEquals(0, uploads.get());
    }
}
