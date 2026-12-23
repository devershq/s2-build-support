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

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

import javax.tools.ToolProvider;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;

/** TestKit 시험에서 함께 쓰는 도구: 임시 Maven 저장소, 프로젝트 파일, 실행, JAR 확인 */
final class TestProjects {

    static final String UTILS = "io.github.devers2.buildsupport.S2BuildUtils";

    static final String RUNNABLE_SERVICE = "META-INF/services/java.lang.Runnable";

    private final Path dir;
    /** 임시 Maven 저장소 */
    final Path repo;

    TestProjects(Path dir) {
        this.dir = dir;
        this.repo = dir.resolve("repo");
    }

    /** 버전 문자열 상수를 가진 클래스 하나를 담은 {@code test:<name>:<version>} 을 임시 저장소에 만든다 */
    void library(String name, String version, String className) throws IOException {
        library(name, version, className, false);
    }

    /** {@code provider} 면 클래스가 Runnable 서비스의 구현이고, JAR 에 {@code META-INF/services/java.lang.Runnable} 이 들어간다 */
    void library(String name, String version, String className, boolean provider) throws IOException {
        library(name, version, className, provider,
                provider ? Map.of(RUNNABLE_SERVICE, "# " + name + "\n" + className) : Map.of()); // 마지막 줄바꿈 없음
    }

    /** {@code files}: JAR 에 함께 넣을 파일 (경로 → 내용) */
    void library(String name, String version, String className, boolean runnable, Map<String, String> files)
            throws IOException {
        int dot = className.lastIndexOf('.');
        Path work = Files.createTempDirectory(dir, "lib");
        Path source = write(work.resolve(className.substring(dot + 1) + ".java"),
                "package " + className.substring(0, dot) + "; public class " + className.substring(dot + 1)
                        + (runnable ? " implements Runnable { public void run() {}" : " {") + " public static String V = \"version " + version + "\"; }");
        Path classes = Files.createDirectories(work.resolve("classes"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", classes.toString(),
                source.toString()));
        Path module = Files.createDirectories(repo.resolve("test/" + name + "/" + version));
        String entry = className.replace('.', '/') + ".class";
        try (var jar = new JarOutputStream(Files.newOutputStream(module.resolve(name + "-" + version + ".jar")))) {
            jar.putNextEntry(new JarEntry(entry));
            jar.write(Files.readAllBytes(classes.resolve(entry)));
            for (Map.Entry<String, String> file : files.entrySet()) {
                jar.putNextEntry(new JarEntry(file.getKey()));
                jar.write(file.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        write(module.resolve(name + "-" + version + ".pom"), """
                <project><modelVersion>4.0.0</modelVersion>
                <groupId>test</groupId><artifactId>%s</artifactId><version>%s</version></project>
                """.formatted(name, version));
    }

    static Path write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    /** 플러그인을 적용하고 마지막에 configureProject 를 부르는 build.gradle */
    String script(String plugins, String body) {
        return """
                plugins {
                    id 'java-library'
                    %s
                    id 'io.github.devers2.buildsupport'
                }
                group = 'demo'
                version = '1.0'
                repositories { maven { url = uri('%s') } }
                %s
                %s.configureProject(project)
                """.formatted(plugins, repo.toUri(), body, UTILS);
    }

    /** {@code out} 이라는 이름의 파일 저장소로 배포하는 설정 */
    static String publishTo(Path out) {
        return "publishing { repositories { maven { name = 'out'; url = uri('" + out.toUri() + "') } } }\n";
    }

    static GradleRunner gradle(Path project, String... arguments) {
        List<String> all = new ArrayList<>(List.of(arguments));
        all.add("--stacktrace");
        return GradleRunner.create().withProjectDir(project.toFile()).withPluginClasspath().withArguments(all);
    }

    static BuildResult run(Path project, String... arguments) {
        return gradle(project, arguments).build();
    }

    static List<String> entries(Path jar) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            return file.stream().map(JarEntry::getName).filter(name -> !name.endsWith("/")).sorted().toList();
        }
    }

    static String text(Path jar, String entry) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            return new String(file.getInputStream(file.getEntry(entry)).readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    static String multiRelease(Path jar) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            return file.getManifest().getMainAttributes().getValue("Multi-Release");
        }
    }
}
