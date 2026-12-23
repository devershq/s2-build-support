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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.gradle.testkit.runner.BuildResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What goes into the JAR must follow what the build really does, not the task names typed on the command line.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * JAR 에 들어가는 내용은 명령에 적은 태스크 이름이 아니라 빌드가 실제로 하는 일을 따라야 합니다.
 */
class PackagingModeTest {

    @TempDir
    Path dir;
    private TestProjects projects;

    @BeforeEach
    void setUp() {
        projects = new TestProjects(dir);
    }

    @ParameterizedTest
    @ValueSource(strings = { "publishMavenJavaPublicationToOutRepository", "pMJPTOR", "release" })
    @DisplayName("축약 이름이나 publish 에 의존하는 태스크로 배포해도 의존성을 합치지 않은 JAR 가 올라간다")
    void everyWayOfPublishingShipsTheStandardJar(String task) throws Exception {
        projects.library("impl", "1.0", "a.b.Foo");
        Path project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        write(project.resolve("src/main/java/demo/X.java"), "package demo; public class X {}");
        write(project.resolve("build.gradle"), projects.script("id 'maven-publish'",
                "dependencies { implementation 'test:impl:1.0' }\n" + publishTo(dir.resolve("out"))
                        + "tasks.register('release') { dependsOn 'publishMavenJavaPublicationToOutRepository' }"));

        run(project, task);

        Path jar = dir.resolve("out/demo/demo/1.0/demo-1.0.jar");
        assertEquals(List.of("META-INF/MANIFEST.MF", "demo/X.class"), entries(jar));
        assertNull(multiRelease(jar));
    }

    @Test
    @DisplayName("배포가 아니면 Fat JAR: 라이선스와 Multi-Release 포함, 배포 뒤에 다시 빌드해도 같다 (configuration cache 포함)")
    void otherBuildsMakeTheFatJar() throws Exception {
        projects.library("impl", "1.0", "a.b.Foo");
        Path project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        write(project.resolve("build.gradle"), projects.script("id 'maven-publish'",
                "dependencies { implementation 'test:impl:1.0' }\n" + publishTo(dir.resolve("out"))));
        Path jar = project.resolve("build/libs/demo-1.0.jar");

        for (String[] arguments : new String[][] { { "jar" }, { "release" }, { "jar", "--configuration-cache" },
                { "jar", "--configuration-cache" } }) {
            boolean publish = arguments[0].equals("release");
            run(project, publish ? new String[] { "publishMavenJavaPublicationToOutRepository" } : arguments);
            assertEquals(!publish, entries(jar).contains("a/b/Foo.class"), String.join(" ", arguments));
            assertEquals(publish ? null : "true", multiRelease(jar), String.join(" ", arguments));
        }
    }

    @Test
    @DisplayName("포함 빌드(includeBuild)로 쓰일 때도 Fat JAR 와 Multi-Release 표시가 유지된다")
    void anIncludedBuildKeepsTheFatJar() throws Exception {
        projects.library("impl", "1.0", "a.b.Foo");
        write(dir.resolve("lib/settings.gradle"), "rootProject.name = 'lib'");
        write(dir.resolve("lib/build.gradle"),
                projects.script("", "dependencies { implementation 'test:impl:1.0' }"));
        write(dir.resolve("app/settings.gradle"), "rootProject.name = 'app'\nincludeBuild '../lib'");
        write(dir.resolve("app/build.gradle"), """
                plugins { id 'java-library'; id 'io.github.devers2.buildsupport' }
                repositories { maven { url = uri('%s') } }
                dependencies { implementation 'demo:lib:1.0' }
                tasks.register('show') { def cp = configurations.runtimeClasspath; inputs.files(cp); doLast { println cp.files } }
                """.formatted(projects.repo.toUri()));

        run(dir.resolve("app"), "show");

        Path jar = dir.resolve("lib/build/libs/lib-1.0.jar");
        assertTrue(entries(jar).contains("a/b/Foo.class"), entries(jar).toString());
        assertEquals("true", multiRelease(jar));
    }

    @Test
    @DisplayName("Fat JAR 를 만들지 않는 로컬 프로젝트의 의존성도 앱의 Fat JAR 에 들어간다")
    void dependenciesOfAPlainLocalProjectAreMerged() throws Exception {
        projects.library("lib", "1.0", "a.lib.Lib");
        Path root = dir.resolve("multi");
        write(root.resolve("settings.gradle"), "rootProject.name = 'multi'\ninclude 'plain', 'app'");
        write(root.resolve("plain/build.gradle"), """
                plugins { id 'java-library' }
                repositories { maven { url = uri('%s') } }
                dependencies { implementation 'test:lib:1.0' }
                """.formatted(projects.repo.toUri()));
        write(root.resolve("plain/src/main/java/plain/P.java"), "package plain; public class P { a.lib.Lib lib; }");
        write(root.resolve("app/build.gradle"), projects.script("", "dependencies { implementation project(':plain') }"));

        run(root, ":app:assemble");

        List<String> entries = entries(root.resolve("app/build/libs/app-1.0.jar"));
        assertTrue(entries.containsAll(List.of("plain/P.class", "a/lib/Lib.class")), entries.toString());
    }

    @Test
    @DisplayName("로컬 프로젝트의 Fat JAR 에 든 옛 버전이 아니라 앱이 해석한 버전이 들어간다")
    void theResolvedVersionWinsOverTheCopyInALocalFatJar() throws Exception {
        projects.library("lib", "1.0", "a.lib.Lib");
        projects.library("lib", "2.0", "a.lib.Lib");
        Path root = dir.resolve("multi");
        write(root.resolve("settings.gradle"), "rootProject.name = 'multi'\ninclude 'fat', 'app'");
        write(root.resolve("fat/build.gradle"), projects.script("", "dependencies { implementation 'test:lib:1.0' }"));
        write(root.resolve("fat/src/main/java/fat/F.java"), "package fat; public class F { a.lib.Lib lib; }");
        write(root.resolve("app/build.gradle"), projects.script("",
                "dependencies { implementation project(':fat'); implementation 'test:lib:2.0' }"));

        run(root, ":app:assemble");

        Path jar = root.resolve("app/build/libs/app-1.0.jar");
        assertTrue(entries(jar).contains("fat/F.class"));
        assertTrue(text(jar, "a/lib/Lib.class").contains("version 2.0"));
    }

    // ---- 서비스 파일

    @Test
    @DisplayName("Fat JAR 는 프로젝트와 의존성의 서비스 파일을 병합하고, 배포 JAR 에는 프로젝트 것만 들어간다")
    void serviceFilesAreMerged() throws Exception {
        projects.library("one", "1.0", "a.one.One", true);
        projects.library("two", "1.0", "a.two.Two", true);
        Path project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        write(project.resolve("src/main/java/demo/Own.java"),
                "package demo; public class Own implements Runnable { public void run() {} }");
        write(project.resolve("src/main/resources/" + RUNNABLE_SERVICE), "demo.Own\n");
        write(project.resolve("src/main/resources/META-INF/services/demo.Other"), "demo.Own\n");
        write(project.resolve("build.gradle"), projects.script("id 'maven-publish'",
                "dependencies { implementation 'test:one:1.0', 'test:two:1.0' }\n" + publishTo(dir.resolve("out"))));
        Path jar = project.resolve("build/libs/demo-1.0.jar");

        run(project, "jar", "--configuration-cache");
        assertEquals(List.of("demo.Own", "a.one.One", "a.two.Two"), text(jar, RUNNABLE_SERVICE).lines().toList());
        assertEquals("demo.Own", text(jar, "META-INF/services/demo.Other").trim());
        assertEquals(1, entries(jar).stream().filter(RUNNABLE_SERVICE::equals).count());

        run(project, "publishMavenJavaPublicationToOutRepository");
        assertEquals("demo.Own", text(dir.resolve("out/demo/demo/1.0/demo-1.0.jar"), RUNNABLE_SERVICE).trim());
    }

    @Test
    @DisplayName("로컬 프로젝트의 Fat JAR 에 적힌 옛 버전의 구현은 해석된 버전에 없으면 서비스 파일에서 뺀다")
    void providersOfTheOldVersionAreDropped() throws Exception {
        projects.library("lib", "1.0", "a.lib.Old", true);
        projects.library("lib", "2.0", "a.lib.New", true);
        Path root = dir.resolve("multi");
        write(root.resolve("settings.gradle"), "rootProject.name = 'multi'\ninclude 'fat', 'app'");
        write(root.resolve("fat/build.gradle"), projects.script("", "dependencies { implementation 'test:lib:1.0' }"));
        write(root.resolve("fat/src/main/java/fat/F.java"),
                "package fat; public class F implements Runnable { public void run() {} }");
        write(root.resolve("fat/src/main/resources/" + RUNNABLE_SERVICE), "fat.F\n");
        write(root.resolve("app/build.gradle"), projects.script("",
                "dependencies { implementation project(':fat'); implementation 'test:lib:2.0' }"));

        run(root, ":app:assemble");

        assertEquals(List.of("a.lib.New", "fat.F"), text(root.resolve("app/build/libs/app-1.0.jar"), RUNNABLE_SERVICE)
                .lines().filter(line -> !line.startsWith("#")).sorted().toList());
    }

    // ---- 소스 JAR

    private Path librarySetup(String extra) throws Exception {
        Path project = dir.resolve("library");
        write(project.resolve("settings.gradle"), "rootProject.name = 'library'");
        write(project.resolve("build.gradle"), projects.script("id 'maven-publish'\nid 'signing'", extra + """
                %1$s.configureLibraryPublishing(project, 'demo', 'd', 'https://github.com/o/r')
                publishing.repositories { maven { name = 'gh'; url = 'https://maven.pkg.github.com/o/r' } }
                tasks.register('ship') { dependsOn 'publishMavenJavaPublicationToCentralPortalRepository' }
                tasks.register('release') { dependsOn 'publishMavenJavaPublicationToGhRepository' }
                """.formatted(UTILS)));
        return project;
    }

    @Test
    @DisplayName("대상을 적지 않은 publish 도 Central 로 올라가므로 소스 JAR 를 만든다")
    void aBarePublishToCentralHasSources() throws Exception {
        BuildResult result = run(librarySetup(""), "publish", "--dry-run");
        assertTrue(result.getOutput().contains(":sourcesJar SKIPPED"), result.getOutput());
    }

    @Test
    @DisplayName("소스 JAR 없이 Central 로 올라가게 되면 업로드 전에 멈춘다")
    void centralWithoutSourcesStops() throws Exception {
        Path project = librarySetup("ext.enableSourceJar = false\n");
        String output = gradle(project, "ship", "--dry-run").buildAndFail().getOutput();
        assertTrue(output.contains("publishToMavenCentral"), output);
        // 이름으로 Central 을 알 수 있으면 사용자가 false 로 지정해도 만든다
        output = run(project, "publishMavenJavaPublicationToCentralPortalRepository", "--dry-run").getOutput();
        assertTrue(output.contains(":sourcesJar SKIPPED"), output);
    }

    @Test
    @DisplayName("publish 가 드러나지 않는 태스크로 비공개로 확인되지 않은 GitHub Packages 에 소스 JAR 를 올리려 하면 멈춘다")
    void sourcesNeverReachAPublicRepositoryUnnoticed() throws Exception {
        // 연결할 수 없는 프록시로 GitHub API 확인을 실패시킨다 (공개로 간주)
        String[] offline = { "--dry-run", "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=1" };
        String output = gradle(librarySetup(""), "release", offline[0], offline[1], offline[2])
                .buildAndFail().getOutput();
        assertTrue(output.contains("ext.enableSourceJar = true"), output);
        run(librarySetup("ext.enableSourceJar = true\n"), "release", offline[0], offline[1], offline[2]);
        run(librarySetup(""), "release", "ship", offline[0], offline[1], offline[2]);
    }

    @Test
    @DisplayName("리포지토리보다 먼저 판단해 뺀 소스 JAR 는 리포지토리가 등록되면 다시 판단한다")
    void sourcesAreReconsideredOnceTheRepositoryIsKnown() throws Exception {
        // GitHub API 를 부르지 않도록 토큰 없이 확인한다: 정보 부족 → CentralPortal 등록 뒤 publish 는 Central 배포로 판단
        Path project = dir.resolve("order");
        write(project.resolve("settings.gradle"), "rootProject.name = 'order'");
        write(project.resolve("build.gradle"), projects.script("id 'maven-publish'\nid 'signing'", """
                %1$s.configurePublishArtifacts(project)
                println 'BEFORE ' + tasks.names.contains('sourcesJar')
                %1$s.configureCentralPortalRepository(project)
                println 'AFTER ' + tasks.names.contains('sourcesJar')
                """.formatted(UTILS)));
        String output = run(project, "publish", "--dry-run").getOutput();
        assertTrue(output.contains("BEFORE false") && output.contains("AFTER true"), output);
    }
}
