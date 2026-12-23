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

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Registration files of Spring must keep the entries of every library when several are merged into one JAR.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * 여러 라이브러리를 한 JAR 로 합칠 때 Spring 의 등록 파일에 모든 라이브러리의 항목이 남아야 합니다.
 */
class RegistrationFilesTest {

    private static final String IMPORTS = "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports";
    private static final String FACTORIES = "META-INF/spring.factories";
    private static final String SCHEMAS = "META-INF/spring.schemas";

    @TempDir
    Path dir;

    private TestProjects libraries() throws Exception {
        TestProjects projects = new TestProjects(dir);
        projects.library("one", "1.0", "a.one.One", false, Map.of(IMPORTS, "# 머리말\na.one.One\n",
                FACTORIES, "org.boot.Listener=\\\n  a.one.One,\\\n  a.one.Second\n",
                SCHEMAS, "http\\://example.com/one.xsd=one/one.xsd\nhttp\\://example.com/same.xsd=one/same.xsd\n",
                "META-INF/spring/aot.factories", "org.Aot=a.one.One\n"));
        projects.library("two", "1.0", "a.two.Two", false, Map.of(IMPORTS, "a.two.Two", FACTORIES,
                "org.boot.Listener=a.two.Two,a.one.One\norg.boot.Other=a.two.Two\n", SCHEMAS,
                "http\\://example.com/two.xsd=two/two.xsd\nhttp\\://example.com/same.xsd=two/same.xsd\n"));
        return projects;
    }

    private static Properties properties(Path jar, String entry) throws Exception {
        Properties properties = new Properties();
        properties.load(new StringReader(text(jar, entry)));
        return properties;
    }

    private Path project(TestProjects projects, String plugins, String body) throws Exception {
        Path project = dir.resolve("demo");
        write(project.resolve("settings.gradle"), "rootProject.name = 'demo'");
        write(project.resolve("src/main/java/demo/Own.java"), "package demo; public class Own { a.one.One one; }");
        write(project.resolve("src/main/resources/" + IMPORTS), "demo.Own\n");
        write(project.resolve("build.gradle"), projects.script(plugins,
                body + "dependencies { implementation 'test:one:1.0', 'test:two:1.0' }"));
        return project;
    }

    @Test
    @DisplayName("Fat JAR: imports 는 줄, factories 는 키별 목록, schemas 는 키를 모으고, 출처가 하나인 파일은 원본 그대로")
    void fatJar() throws Exception {
        Path project = project(libraries(), "", "");
        run(project, "jar");
        Path jar = project.resolve("build/libs/demo-1.0.jar");

        assertEquals(List.of("demo.Own", "a.one.One", "a.two.Two"), text(jar, IMPORTS).lines().toList());
        assertEquals(Map.of("org.boot.Listener", "a.one.One,a.one.Second,a.two.Two", "org.boot.Other", "a.two.Two"),
                properties(jar, FACTORIES));
        assertEquals(Map.of("http://example.com/one.xsd", "one/one.xsd", "http://example.com/two.xsd", "two/two.xsd",
                "http://example.com/same.xsd", "one/same.xsd"), properties(jar, SCHEMAS));
        assertEquals("org.Aot=a.one.One\n", text(jar, "META-INF/spring/aot.factories"));
        for (String file : List.of(IMPORTS, FACTORIES, SCHEMAS)) {
            assertEquals(1, entries(jar).stream().filter(file::equals).count(), file);
        }
    }

    @Test
    @DisplayName("Shadow JAR: 같은 규칙으로 병합하고 재배치한 클래스 이름으로 바꾼다 (configuration cache 재사용 포함)")
    void shadowJar() throws Exception {
        Path project = project(libraries(), "id 'com.gradleup.shadow'", "ext.shadedPackagePrefix = 'x.shaded'\n");
        Path jar = project.resolve("build/libs/demo-1.0.jar");
        for (int i = 0; i < 2; i++) {
            run(project, "clean", "shadowJar", "--configuration-cache");

            assertEquals(Set.of("demo.Own", "x.shaded.a.one.One", "x.shaded.a.two.Two"),
                    Set.copyOf(text(jar, IMPORTS).lines().toList()));
            assertEquals("x.shaded.a.one.One,x.shaded.a.one.Second,x.shaded.a.two.Two",
                    properties(jar, FACTORIES).getProperty("org.boot.Listener"));
            assertEquals(3, properties(jar, SCHEMAS).size());
            assertEquals("x.shaded.a.one.One", properties(jar, "META-INF/spring/aot.factories").getProperty("org.Aot"));
            for (String file : List.of(IMPORTS, FACTORIES, SCHEMAS)) {
                assertEquals(1, entries(jar).stream().filter(file::equals).count(), file);
            }
        }
    }

    @Test
    @DisplayName("Groovy 확장 모듈은 형식이 달라 첫 파일을 그대로 두고, 병합 결과는 실행할 때마다 같다")
    void groovyModuleAndStableOutput() throws Exception {
        RegistrationFiles files = new RegistrationFiles();
        for (String library : List.of("one", "two")) {
            files.add(RegistrationFiles.GROOVY_EXTENSION_MODULE, ("moduleName=" + library).getBytes(StandardCharsets.UTF_8),
                    name -> false, name -> name);
            files.add(FACTORIES, ("k=" + library).getBytes(StandardCharsets.UTF_8), name -> false, name -> name);
        }
        Map<String, byte[]> results = files.results();
        assertEquals("moduleName=one", new String(results.get(RegistrationFiles.GROOVY_EXTENSION_MODULE)));
        assertEquals("k=one,two\n", new String(results.get(FACTORIES)));
        assertFalse(RegistrationFiles.isMerged("META-INF/services/org/apache/camel/Component"));
        assertFalse(RegistrationFiles.isMerged("META-INF/spring-configuration-metadata.json"));
    }
}
