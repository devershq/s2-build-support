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

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.tools.ToolProvider;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Relocation must not move the packages of {@code api} dependencies, even when they share the relocated prefix with an
 * {@code implementation} dependency.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * 재배치(relocation)는 {@code implementation} 의존성과 같은 접두어를 쓰는 {@code api} 의존성의 패키지를 옮기지 않아야 합니다.
 */
class ShadowRelocationTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("api 의존성 패키지는 impl 의존성과 접두어(a.b)가 같아도 재배치하지 않는다")
    void apiPackagesSharingThePrefixAreNotRelocated() throws Exception {
        Path repo = dir.resolve("repo");
        module(repo, "api", "a.b.api", "Bar");
        module(repo, "impl", "a.b.impl", "Foo");

        Path project = Files.createDirectories(dir.resolve("demo"));
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name = 'demo'\n");
        Files.writeString(project.resolve("build.gradle"), """
                plugins {
                    id 'java-library'
                    id 'com.gradleup.shadow'
                    id 'io.github.devers2.buildsupport'
                }
                group = 'demo'
                version = '1.0'
                repositories { maven { url = uri('%s') } }
                ext.shadedPackagePrefix = 'x.shaded'
                dependencies {
                    api 'test:api:1.0'
                    implementation 'test:impl:1.0'
                }
                io.github.devers2.buildsupport.S2BuildUtils.configureProject(project)
                """.formatted(repo.toUri()));
        Path src = Files.createDirectories(project.resolve("src/main/java/demo"));
        Files.writeString(src.resolve("Use.java"),
                "package demo; public class Use { public a.b.api.Bar bar; a.b.impl.Foo foo; }");

        BuildResult result = GradleRunner.create().withProjectDir(project.toFile()).withPluginClasspath()
                .withArguments("shadowJar", "--stacktrace").build();

        File jar = project.resolve("build/libs/demo-1.0.jar").toFile();
        assertTrue(jar.isFile(), result.getOutput());
        try (JarFile zip = new JarFile(jar)) {
            assertNotNull(zip.getEntry("x/shaded/a/b/impl/Foo.class"), "impl 은 재배치");
            assertNotNull(zip.getEntry("a/b/api/Bar.class"), "api 는 원래 패키지 그대로");
            String use = new String(zip.getInputStream(zip.getEntry("demo/Use.class")).readAllBytes(),
                    StandardCharsets.ISO_8859_1);
            assertTrue(use.contains("x/shaded/a/b/impl/Foo"), "impl 참조는 재배치된 이름");
            assertTrue(use.contains("a/b/api/Bar") && !use.contains("x/shaded/a/b/api/Bar"),
                    "api 참조는 원래 이름이어야 사용하는 쪽에서 깨지지 않는다");
        }
    }

    @Test
    @DisplayName("from(components.java) Publication 도 Shadow 배포 모드로 배포된다 (재배치 jar, api 만 담은 POM, module metadata 없음)")
    void shadedPublicationFromTheJavaComponentPublishes() throws Exception {
        Path repo = dir.resolve("repo");
        module(repo, "api", "a.b.api", "Bar");
        module(repo, "impl", "a.b.impl", "Foo");
        Path out = dir.resolve("out");

        Path project = Files.createDirectories(dir.resolve("demo"));
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name = 'demo'\n");
        Files.writeString(project.resolve("build.gradle"), """
                plugins {
                    id 'java-library'
                    id 'maven-publish'
                    id 'com.gradleup.shadow'
                    id 'io.github.devers2.buildsupport'
                }
                group = 'demo'
                version = '1.0'
                repositories { maven { url = uri('%s') } }
                ext.shadedPackagePrefix = 'x.shaded'
                dependencies {
                    api 'test:api:1.0'
                    implementation 'test:impl:1.0'
                }
                java { withSourcesJar(); withJavadocJar() } // s2-util(configureLibraryPublishing)과 같은 구성
                publishing {
                    publications { mavenJava(MavenPublication) { from components.java } }
                    repositories { maven { name = 'out'; url = uri('%s') } }
                }
                io.github.devers2.buildsupport.S2BuildUtils.configureProject(project)
                """.formatted(repo.toUri(), out.toUri()));
        Path src = Files.createDirectories(project.resolve("src/main/java/demo"));
        Files.writeString(src.resolve("Use.java"),
                "package demo; public class Use { public a.b.api.Bar bar; a.b.impl.Foo foo; }");

        BuildResult result = GradleRunner.create().withProjectDir(project.toFile()).withPluginClasspath()
                .withArguments("publishMavenJavaPublicationToOutRepository", "--stacktrace").build();

        Path published = out.resolve("demo/demo/1.0");
        try (JarFile zip = new JarFile(published.resolve("demo-1.0.jar").toFile())) {
            assertNotNull(zip.getEntry("x/shaded/a/b/impl/Foo.class"), result.getOutput());
            assertNull(zip.getEntry("a/b/api/Bar.class"), "배포 모드에서 api 는 jar 에 넣지 않는다");
        }
        String pom = Files.readString(published.resolve("demo-1.0.pom"));
        assertTrue(pom.contains("<artifactId>api</artifactId>"), pom);
        assertFalse(pom.contains("<artifactId>impl</artifactId>"), "재배치되어 들어간 impl 은 POM 에 없어야 한다: " + pom);
        assertFalse(Files.exists(published.resolve("demo-1.0.module")), "component 기준 메타데이터는 배포하지 않는다");
    }

    @Test
    @DisplayName("한 단계짜리 패키지(org)의 의존성은 그 패키지 클래스만 재배치한다 (JDK 의 org.w3c 참조는 그대로)")
    void singleSegmentPackagesRelocateOnlyTheirOwnClasses() throws Exception {
        Path repo = dir.resolve("repo");
        module(repo, "flat", "org", "Top");

        Path project = Files.createDirectories(dir.resolve("demo"));
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name = 'demo'\n");
        Files.writeString(project.resolve("build.gradle"), """
                plugins {
                    id 'java-library'
                    id 'com.gradleup.shadow'
                    id 'io.github.devers2.buildsupport'
                }
                group = 'demo'
                version = '1.0'
                repositories { maven { url = uri('%s') } }
                ext.shadedPackagePrefix = 'x.shaded'
                dependencies { implementation 'test:flat:1.0' }
                io.github.devers2.buildsupport.S2BuildUtils.configureProject(project)
                """.formatted(repo.toUri()));
        Path src = Files.createDirectories(project.resolve("src/main/java/demo"));
        Files.writeString(src.resolve("Use.java"),
                "package demo; public class Use { org.Top top; public org.w3c.dom.Node node; }");

        BuildResult result = GradleRunner.create().withProjectDir(project.toFile()).withPluginClasspath()
                .withArguments("shadowJar", "--stacktrace").build();

        try (JarFile zip = new JarFile(project.resolve("build/libs/demo-1.0.jar").toFile())) {
            assertNotNull(zip.getEntry("x/shaded/org/Top.class"), result.getOutput());
            String use = new String(zip.getInputStream(zip.getEntry("demo/Use.class")).readAllBytes(),
                    StandardCharsets.ISO_8859_1);
            assertTrue(use.contains("x/shaded/org/Top"), "의존성 클래스는 재배치");
            assertTrue(use.contains("org/w3c/dom/Node") && !use.contains("x/shaded/org/w3c"),
                    "JDK 의 org.w3c 참조까지 옮기면 실행 중에 클래스를 찾지 못한다");
        }
    }

    @Test
    @DisplayName("Shadow 배포 JAR 에 로컬 프로젝트가 쓰는 의존성도 재배치되어 들어간다 (POM 에 없으므로 빠지면 사용하는 쪽에서 깨짐)")
    void dependenciesOfLocalProjectsAreShaded() throws Exception {
        TestProjects projects = new TestProjects(dir);
        projects.library("impl", "1.0", "a.b.Foo");
        Path root = dir.resolve("multi");
        TestProjects.write(root.resolve("settings.gradle"), "rootProject.name = 'multi'\ninclude 'core', 'lib'");
        TestProjects.write(root.resolve("core/build.gradle"),
                projects.script("", "dependencies { implementation 'test:impl:1.0' }"));
        TestProjects.write(root.resolve("core/src/main/java/core/C.java"), "package core; public class C { a.b.Foo f; }");
        TestProjects.write(root.resolve("lib/build.gradle"),
                projects.script("id 'maven-publish'\nid 'com.gradleup.shadow'", "ext.shadedPackagePrefix = 'x.shaded'\n"
                        + "dependencies { implementation project(':core') }\n" + TestProjects.publishTo(dir.resolve("out"))));

        TestProjects.run(root, ":lib:publishMavenJavaPublicationToOutRepository");

        Path jar = dir.resolve("out/demo/lib/1.0/lib-1.0.jar");
        assertTrue(TestProjects.entries(jar).contains("x/shaded/a/b/Foo.class"), TestProjects.entries(jar).toString());
        assertTrue(TestProjects.text(jar, "core/C.class").contains("x/shaded/a/b/Foo"));
    }

    @Test
    @DisplayName("check 의 testArtifact 는 build 와 같은 재배치된 JAR 를 검증한다")
    void checkVerifiesTheRelocatedJar() throws Exception {
        TestProjects projects = new TestProjects(dir);
        projects.library("impl", "1.0", "a.b.Foo");
        Path project = dir.resolve("demo");
        TestProjects.write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        TestProjects.write(project.resolve("src/main/java/demo/X.java"), """
                package demo;
                public class X {
                    public static void main(String[] args) {
                        System.out.println("USES " + a.b.Foo.class.getName());
                    }
                }
                """);
        TestProjects.write(project.resolve("build.gradle"),
                projects.script("id 'com.gradleup.shadow'", "ext.shadedPackagePrefix = 'x.shaded'\n"
                        + "ext.artifactTestClassNames = ['demo.X']\ndependencies { implementation 'test:impl:1.0' }"));

        BuildResult result = TestProjects.run(project, "check");

        assertTrue(result.getOutput().contains("USES x.shaded.a.b.Foo"), result.getOutput());
        assertFalse(Files.exists(project.resolve("build/libs/demo-1.0-all.jar")));
    }

    @Test
    @DisplayName("서비스 파일은 병합되고 재배치한 클래스 이름으로 바뀌어 ServiceLoader 가 모두 찾는다")
    void serviceFilesAreMergedAndRelocated() throws Exception {
        TestProjects projects = new TestProjects(dir);
        projects.library("one", "1.0", "a.one.One", true);
        projects.library("two", "1.0", "a.two.Two", true);
        Path project = dir.resolve("demo");
        TestProjects.write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        TestProjects.write(project.resolve("src/main/resources/" + TestProjects.RUNNABLE_SERVICE), "demo.X\n");
        TestProjects.write(project.resolve("src/main/java/demo/X.java"), """
                package demo;
                public class X implements Runnable {
                    public void run() {}
                    public static void main(String[] args) {
                        for (Runnable found : java.util.ServiceLoader.load(Runnable.class)) {
                            System.out.println("FOUND " + found.getClass().getName());
                        }
                    }
                }
                """);
        TestProjects.write(project.resolve("build.gradle"),
                projects.script("id 'com.gradleup.shadow'", "ext.shadedPackagePrefix = 'x.shaded'\n"
                        + "ext.artifactTestClassNames = ['demo.X']\n"
                        + "dependencies { implementation 'test:one:1.0', 'test:two:1.0' }"));

        TestProjects.run(project, "testArtifact");

        String providers = TestProjects.text(project.resolve("build/libs/demo-1.0.jar"), TestProjects.RUNNABLE_SERVICE);
        assertEquals(java.util.List.of("demo.X", "x.shaded.a.one.One", "x.shaded.a.two.Two"),
                providers.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).sorted().toList());
        // 최종 JAR 만으로 실행해도 모두 찾는다
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                project.resolve("build/libs/demo-1.0.jar").toString(), "demo.X").redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        assertEquals(3, output.lines().filter(line -> line.startsWith("FOUND ")).count(), output);
    }

    @Test
    @DisplayName("Shadow 빌드에도 로컬 프로젝트의 Fat JAR 에 든 옛 버전이 아니라 앱이 해석한 버전이 들어간다")
    void theResolvedVersionWinsInShadowMode() throws Exception {
        TestProjects projects = new TestProjects(dir);
        projects.library("lib", "1.0", "a.lib.Lib");
        projects.library("lib", "2.0", "a.lib.Lib");
        Path root = dir.resolve("multi");
        TestProjects.write(root.resolve("settings.gradle"), "rootProject.name = 'multi'\ninclude 'fat', 'app'");
        TestProjects.write(root.resolve("fat/build.gradle"),
                projects.script("", "dependencies { implementation 'test:lib:1.0' }"));
        TestProjects.write(root.resolve("fat/src/main/java/fat/F.java"), "package fat; public class F { a.lib.Lib lib; }");
        TestProjects.write(root.resolve("app/build.gradle"),
                projects.script("id 'com.gradleup.shadow'", "ext.shadedPackagePrefix = 'x.shaded'\n"
                        + "dependencies { implementation project(':fat'); implementation 'test:lib:2.0' }"));

        TestProjects.run(root, ":app:assemble");

        Path jar = root.resolve("app/build/libs/app-1.0.jar");
        assertTrue(TestProjects.entries(jar).contains("fat/F.class") || TestProjects.entries(jar).contains("x/shaded/fat/F.class"),
                TestProjects.entries(jar).toString());
        assertTrue(TestProjects.text(jar, "x/shaded/a/lib/Lib.class").contains("version 2.0"));
    }

    @Test
    @DisplayName("의존성과 앞 두 단계 패키지가 같아도 프로젝트 자신과 api 로컬 프로젝트의 클래스는 옮기지 않는다")
    void ownPackagesAreNotRelocated() throws Exception {
        TestProjects projects = new TestProjects(dir);
        projects.library("impl", "1.0", "com.acme.util.Foo");
        Path root = dir.resolve("multi");
        TestProjects.write(root.resolve("settings.gradle"), "rootProject.name = 'multi'\ninclude 'core', 'app'");
        TestProjects.write(root.resolve("core/build.gradle"), projects.script("", ""));
        TestProjects.write(root.resolve("core/src/main/java/com/acme/core/C.java"),
                "package com.acme.core; public class C {}");
        TestProjects.write(root.resolve("app/src/main/java/com/acme/app/X.java"),
                "package com.acme.app; public class X { com.acme.util.Foo f; public com.acme.core.C c; }");
        TestProjects.write(root.resolve("app/build.gradle"),
                projects.script("id 'com.gradleup.shadow'", "ext.shadedPackagePrefix = 'x.shaded'\n"
                        + "dependencies { implementation 'test:impl:1.0'; api project(':core') }"));

        TestProjects.run(root, ":app:shadowJar");

        Path jar = root.resolve("app/build/libs/app-1.0.jar");
        String use = TestProjects.text(jar, "com/acme/app/X.class");
        assertTrue(use.contains("x/shaded/com/acme/util/Foo"), "의존성은 재배치");
        assertTrue(use.contains("com/acme/core/C") && !use.contains("x/shaded/com/acme/core"), "api 로컬 프로젝트는 그대로");
    }

    /** 클래스 하나를 담은 jar 와 pom 을 Maven 형식 저장소에 만든다 */
    private void module(Path repo, String name, String pkg, String cls) throws Exception {
        Path src = Files.createDirectories(dir.resolve("src-" + name + "/" + pkg.replace('.', '/')));
        Path java = src.resolve(cls + ".java");
        Files.writeString(java, "package " + pkg + "; public class " + cls + " {}");
        Path classes = Files.createDirectories(dir.resolve("classes-" + name));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", classes.toString(),
                java.toString()));

        Path moduleDir = Files.createDirectories(repo.resolve("test/" + name + "/1.0"));
        String entry = pkg.replace('.', '/') + "/" + cls + ".class";
        try (ZipOutputStream zip = new ZipOutputStream(
                new FileOutputStream(moduleDir.resolve(name + "-1.0.jar").toFile()))) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(Files.readAllBytes(classes.resolve(entry)));
            zip.closeEntry();
        }
        Files.writeString(moduleDir.resolve(name + "-1.0.pom"), """
                <project><modelVersion>4.0.0</modelVersion>
                <groupId>test</groupId><artifactId>%s</artifactId><version>1.0</version></project>
                """.formatted(name));
    }
}
