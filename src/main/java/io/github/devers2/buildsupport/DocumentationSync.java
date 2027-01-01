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

import static io.github.devers2.buildsupport.S2BuildUtils.info;
import static io.github.devers2.buildsupport.S2BuildUtils.warn;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gradle.api.Project;
import org.gradle.api.artifacts.Dependency;

/**
 * Keeps the versions in README files and the version catalog in step with the project.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * README 와 버전 카탈로그의 버전을 프로젝트에 맞춥니다.
 */
final class DocumentationSync {

    private DocumentationSync() {}

    /** {@link S2BuildUtils#updateReadmeWithVersionAndDependencies(Project, File)} 구현 */
    static void updateReadmeWithVersionAndDependencies(Project project, File file) {
        if (!file.exists())
            return;
        if (skipInIncludedBuild(project, file.getName())) {
            return;
        }

        // 모든 의존성(dependencies {}) 선언이 완료된 후 정확히 수집하기 위해 afterEvaluate로 지연 실행
        if (!project.getState().getExecuted()) {
            project.afterEvaluate(p -> updateReadmeWithVersionAndDependencies(p, file));
            return;
        }

        try {
            String content = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            String original = content;
            String currentVersion = project.getVersion().toString();
            String today = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));

            // 1. S2 아티팩트 및 플러그인 버전 동기화 로직 (Quick Start 의존성 및 하단 버전 고지)
            Map<String, String> artifactVersions = new HashMap<>();
            if (isValidVersion(currentVersion)) {
                artifactVersions.put(project.getName(), currentVersion);
            }
            Project root = project.getRootProject();
            String rootVer = root.getVersion().toString();
            if (isValidVersion(rootVer)) {
                artifactVersions.put(root.getName(), rootVer);
            }
            for (Project sub : root.getSubprojects()) {
                String subVer = sub.getVersion().toString();
                if (!isValidVersion(subVer)) {
                    // Gradle 설정 순서로 인해 아직 서브프로젝트의 version이 평가되지 않은 경우 직접 파일에서 확인
                    File subBuildFile = new File(sub.getProjectDir(), "build.gradle.kts");
                    if (!subBuildFile.exists()) {
                        subBuildFile = new File(sub.getProjectDir(), "build.gradle");
                    }
                    if (subBuildFile.exists()) {
                        try {
                            String bContent = new String(Files.readAllBytes(subBuildFile.toPath()),
                                    StandardCharsets.UTF_8);
                            Matcher m = Pattern.compile("(?:^|\\n)\\s*version\\s*=\\s*['\"]([^'\"]+)['\"]")
                                    .matcher(bContent);
                            if (m.find()) {
                                subVer = m.group(1).trim();
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
                if (isValidVersion(subVer)) {
                    artifactVersions.put(sub.getName(), subVer);
                }
            }

            // 1-0. Gradle Version Catalog (gradle/libs.versions.toml)에서 외부 의존성 및 플러그인 버전 보강
            Map<String, String> pluginVersions = new HashMap<>();
            populateFromVersionCatalog(project, artifactVersions, pluginVersions);
            // 스냅샷 번호는 적지 않는다 — 설치 안내에는 누구나 받을 수 있는 마지막 정식 번호가 남아야 한다
            artifactVersions.values().removeIf(PublishRules::isSnapshot);
            pluginVersions.values().removeIf(PublishRules::isSnapshot);

            // 1-1. 각 아티팩트의 Gradle, Maven 의존성 및 버전 줄 자동 치환
            for (Map.Entry<String, String> entry : artifactVersions.entrySet()) {
                String artifactId = entry.getKey();
                String ver = entry.getValue();
                if (!isValidVersion(ver)) {
                    continue;
                }

                // Gradle 의존성 치환: implementation 'io.github.devers2:s2-core:x.x.x', implementation("io.github.devers2:s2-core:x.x.x")
                Pattern gradleDepPattern = Pattern.compile(
                        "(\\b(?:api|implementation|compileOnly|compileOnlyApi|runtimeOnly|annotationProcessor|classpath"
                                + "|test(?:Implementation|CompileOnly|RuntimeOnly))[ \\t]*\\(?[ \\t]*['\"](?:io\\.github\\.devers2(?:\\.internal)?):\\Q"
                                + artifactId + "\\E:)[^'\"]+(['\"])");
                content = gradleDepPattern.matcher(content).replaceAll("$1" + ver + "$2");

                // Maven 의존성 치환: <artifactId>s2-core</artifactId>\s*<version>x.x.x</version>
                Pattern mavenDepPattern = Pattern
                        .compile("(<artifactId>\\Q" + artifactId + "\\E</artifactId>\\s*<version>)[^<]+(</version>)");
                content = mavenDepPattern.matcher(content).replaceAll("$1" + ver + "$2");

                // 마크다운 인라인 백틱 의존성 치환: `io.github.devers2:s2-validator:x.x.x`
                Pattern inlineDepPattern = Pattern
                        .compile("(`(?:io\\.github\\.devers2(?:\\.internal)?):\\Q" + artifactId + "\\E:)[^`]+(`)");
                content = inlineDepPattern.matcher(content).replaceAll("$1" + ver + "$2");

                // 하단 버전 고지 치환: s2-xxx Version: x.x.x (YYYY-MM-DD)
                Pattern vPattern = Pattern
                        .compile("(\\b\\Q" + artifactId + "\\E Version): ([\\w\\.\\-]+) \\((\\d{4}-\\d{2}-\\d{2})\\)");
                Matcher vMatcher = vPattern.matcher(content);
                if (vMatcher.find()) {
                    String existingVersion = vMatcher.group(2);
                    if (!existingVersion.equals(ver)) {
                        content = content.replace(vMatcher.group(0),
                                vMatcher.group(1) + ": " + ver + " (" + today + ")");
                    }
                }
            }

            // 1-2. Gradle 플러그인 버전 치환: id("io.github.devers2.buildsupport") version "x.x.x"
            if (artifactVersions.containsKey("s2-build-support")) {
                pluginVersions.putIfAbsent("io.github.devers2.buildsupport", artifactVersions.get("s2-build-support"));
            }
            if (artifactVersions.containsKey("s2-validator-plugin")) {
                pluginVersions.putIfAbsent("io.github.devers2.validator", artifactVersions.get("s2-validator-plugin"));
            }

            for (Map.Entry<String, String> entry : pluginVersions.entrySet()) {
                String pluginId = entry.getKey();
                String ver = entry.getValue();
                Pattern pluginPattern = Pattern.compile(
                        "(\\bid\\s*\\(?\\s*['\"]\\Q" + pluginId + "\\E['\"']\\s*\\)?\\s+version\\s+['\"])[^'\"]+(['\"])");
                content = pluginPattern.matcher(content).replaceAll("$1" + ver + "$2");
            }

            // 2. 의존성 정보 수집함
            List<String> depLines = collectDependencies(project);

            // 3. 마커 및 블록 처리함 (따옴표와 괄호 혼용 문제를 해결하기 위해 범용 패턴 사용함)
            // 아래 패턴은 [//]: # '...' 또는 [//]: # (...) 또는 [//]: # "..." 형식을 모두 찾아냄
            String startMarkerPattern = "\\[//\\]: # [\\'\\\"\\(]S2_DEPS_INFO_START[\\'\\\"\\)]";
            String endMarkerPattern = "\\[//\\]: # [\\'\\\"\\(]S2_DEPS_INFO_END[\\'\\\"\\)]";

            // 표준 마커 (업데이트 시 이 형식으로 통일함)
            String stdStartMarker = "[//]: # 'S2_DEPS_INFO_START'";
            String stdEndMarker = "[//]: # 'S2_DEPS_INFO_END'";

            boolean isKorean = "README.ko.md".equals(file.getName()) || file.getName().contains(".ko.");

            Pattern fullBlockPattern = Pattern.compile("\n?" + startMarkerPattern + ".*?" + endMarkerPattern,
                    Pattern.DOTALL);
            if (depLines.isEmpty()) {
                // 안내할 의존성이 없어졌으면 내용만 비운다 (마커는 다시 생겼을 때의 위치로 남긴다)
                content = fullBlockPattern.matcher(content)
                        .replaceAll(Matcher.quoteReplacement("\n" + stdStartMarker + "\n\n" + stdEndMarker));
            } else {
                StringBuilder depsBlock = new StringBuilder();
                depsBlock.append("\n").append(stdStartMarker).append("\n\n---\n\n");
                // 버전을 적은 implementation 줄로 안내하면 붙여 넣은 앱의 Spring 버전이 바뀌어 기동하지 못할 수 있으므로, 이름과 버전만 표로 적는다
                if (isKorean) {
                    depsBlock.append("**선택 기능에 필요한 라이브러리** — 해당 기능을 쓸 때만 필요하고, 없어도 나머지 기능은 그대로 동작합니다. ");
                    depsBlock.append("앱에 이미 있는 라이브러리(Spring Boot 스타터나 서블릿 컨테이너가 가져온 것 포함)는 다시 추가하지 말고 그 버전을 그대로 쓰십시오. ");
                    depsBlock.append("아래 버전은 이 라이브러리를 빌드할 때 쓴 것이며, 앱의 Spring 을 여기에 맞춰 바꾸면 앱이 기동하지 못할 수 있습니다.\n\n");
                    depsBlock.append("| 라이브러리 | 빌드에 쓴 버전 |\n|---|---|\n");
                } else {
                    depsBlock.append("**Libraries for optional features** — each one is needed only when you use a feature that depends on it; ");
                    depsBlock.append("everything else works without it. If your application already has the library (including through a Spring Boot ");
                    depsBlock.append("starter or the servlet container), keep that version instead of adding it again. The versions below are the ones ");
                    depsBlock.append("this library was built with; changing your application's Spring to match them can keep the application from starting.\n\n");
                    depsBlock.append("| Library | Built with |\n|---|---|\n");
                }
                for (String dl : depLines)
                    depsBlock.append(dl).append("\n");
                depsBlock.append("\n").append(stdEndMarker);

                // 4. 기존 블록 교체 또는 추가 로직임
                if (fullBlockPattern.matcher(content).find()) {
                    // 기존에 어떤 형태의 마커가 있든 새 블록으로 교체함 (중복 방지 핵심)
                    content = fullBlockPattern.matcher(content).replaceAll(Matcher.quoteReplacement(depsBlock.toString()));
                } else if ("README.md".equals(file.getName())) {
                    // 마커가 없는 경우: 기본 영문 메인 README.md에만 파일 끝에 추가함 (다국어 서브 문서에 원치 않는 내용 강제 삽입 방지)
                    content = content.trim() + "\n\n" + depsBlock.toString();
                }
            }

            // Written only when something changed, so files and editors are not touched on every build | 바뀐 경우에만 씀
            if (!content.equals(original)) {
                Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            warn(project, "⚠️ [README 업데이트] " + file.getName() + " 업데이트 실패: " + e.getMessage(),
                    "⚠️ [README Update] Failed to update " + file.getName() + ": " + e.getMessage());
        }
    }

    /**
     * Skips a version sync when this build runs inside another one (a composite build). Project properties such as
     * {@code -Pversion=1.0.0} given to the outer build apply to every included build, so a sync there would write the
     * outer build's version into this build's README, catalog and other files.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 다른 빌드에 포함되어(composite build) 실행 중이면 버전 동기화를 건너뜁니다. 바깥 빌드에 준 {@code -Pversion=1.0.0} 같은 프로젝트 속성은
     * 포함된 모든 빌드에 적용되므로, 여기서 동기화하면 바깥 빌드의 버전이 이 빌드의 README·카탈로그 등에 기록됩니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @param target  What would have been updated, for the log | 갱신할 대상 (로그용)
     * @return {@code true} when skipped | 건너뛰었으면 {@code true}
     */
    static boolean skipInIncludedBuild(Project project, String target) {
        if (project.getGradle().getParent() == null) {
            return false;
        }
        project.getLogger().info("ℹ️ [" + project.getName() + "] included in another build; not syncing the version into "
                + target + " | 다른 빌드에 포함되어 실행 중이라 " + target + " 의 버전을 동기화하지 않습니다");
        return true;
    }

    private static boolean isValidVersion(String ver) {
        return ver != null && !ver.trim().isEmpty() && !"unspecified".equalsIgnoreCase(ver.trim());
    }

    /**
     * gradle/libs.versions.toml (Version Catalog) 파일에서 버전 및 의존성/플러그인 매핑을 추출하여 artifactVersions 및 pluginVersions에 보강합니다.
     */
    private static void populateFromVersionCatalog(Project project, Map<String, String> artifactVersions,
            Map<String, String> pluginVersions) {
        File tomlFile = new File(project.getRootDir(), "gradle/libs.versions.toml");
        if (!tomlFile.exists()) {
            tomlFile = new File(project.getProjectDir(), "gradle/libs.versions.toml");
        }
        if (!tomlFile.exists()) {
            return;
        }

        try {
            List<String> lines = Files.readAllLines(tomlFile.toPath(), StandardCharsets.UTF_8);
            Map<String, String> tomlVersions = new HashMap<>();
            String currentSection = "";

            for (String line : lines) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }

                if (line.startsWith("[") && line.endsWith("]")) {
                    currentSection = line.substring(1, line.length() - 1).trim();
                    continue;
                }

                if ("versions".equals(currentSection)) {
                    Matcher m = Pattern.compile("^([\\w\\.\\-]+)\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(line);
                    if (m.find()) {
                        String key = m.group(1).trim();
                        String ver = m.group(2).trim();
                        if (isValidVersion(ver)) {
                            tomlVersions.put(key, ver);
                        }
                    }
                } else if ("libraries".equals(currentSection)) {
                    Matcher nameMatcher = Pattern.compile("name\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(line);
                    if (nameMatcher.find()) {
                        String name = nameMatcher.group(1).trim();
                        String ver = null;
                        Matcher refMatcher = Pattern.compile("version\\.ref\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(line);
                        if (refMatcher.find()) {
                            ver = tomlVersions.get(refMatcher.group(1).trim());
                        } else {
                            Matcher verMatcher = Pattern.compile("version\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(line);
                            if (verMatcher.find()) {
                                ver = verMatcher.group(1).trim();
                            }
                        }
                        if (isValidVersion(ver)) {
                            artifactVersions.putIfAbsent(name, ver);
                        }
                    }
                } else if ("plugins".equals(currentSection)) {
                    Matcher idMatcher = Pattern.compile("id\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(line);
                    if (idMatcher.find()) {
                        String pluginId = idMatcher.group(1).trim();
                        String ver = null;
                        Matcher refMatcher = Pattern.compile("version\\.ref\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(line);
                        if (refMatcher.find()) {
                            ver = tomlVersions.get(refMatcher.group(1).trim());
                        } else {
                            Matcher verMatcher = Pattern.compile("version\\s*=\\s*['\"]([^'\"]+)['\"]").matcher(line);
                            if (verMatcher.find()) {
                                ver = verMatcher.group(1).trim();
                            }
                        }
                        if (isValidVersion(ver)) {
                            pluginVersions.putIfAbsent(pluginId, ver);
                        }
                    }
                }
            }

            // 추가 s2 관련 규칙 기반 보강 (s2-util 버전을 통해 s2-core, s2-validator, s2-jpa 매핑)
            if (tomlVersions.containsKey("s2-util")) {
                String utilVer = tomlVersions.get("s2-util");
                String[] s2UtilModules = { "s2-util", "s2-core", "s2-validator", "s2-jpa" };
                for (String mod : s2UtilModules) {
                    artifactVersions.putIfAbsent(mod, utilVer);
                }
            }
            if (tomlVersions.containsKey("s2-validator-plugin")) {
                String pluginVer = tomlVersions.get("s2-validator-plugin");
                artifactVersions.putIfAbsent("s2-validator-plugin", pluginVer);
                pluginVersions.putIfAbsent("io.github.devers2.validator", pluginVer);
            }
            if (tomlVersions.containsKey("s2-build-support")) {
                String buildVer = tomlVersions.get("s2-build-support");
                artifactVersions.putIfAbsent("s2-build-support", buildVer);
                pluginVersions.putIfAbsent("io.github.devers2.buildsupport", buildVer);
            }

        } catch (Exception ignored) {
            // Version catalog 파일이 없거나 파싱 오류 시 무시
        }
    }

    /** {@link S2BuildUtils#syncVersionToCatalog(Project, Object, String, String)} 구현 */
    static void syncVersionToCatalog(Project project, Object customTomlPath, String versionKey, String newVersion) {
        if (skipInIncludedBuild(project, "libs.versions.toml")) {
            return;
        }
        if (!isValidVersion(newVersion) || versionKey == null || versionKey.trim().isEmpty()) {
            return;
        }

        File tomlFile = resolveVersionCatalogFile(project, customTomlPath);
        if (tomlFile == null || !tomlFile.exists()) {
            return;
        }

        try {
            String content = new String(Files.readAllBytes(tomlFile.toPath()), StandardCharsets.UTF_8);
            Pattern pattern = Pattern.compile("(?m)^(\\s*\\Q" + versionKey + "\\E\\s*=\\s*['\"])([^'\"]+)(['\"])");
            Matcher matcher = pattern.matcher(content);
            if (matcher.find()) {
                String existingVer = matcher.group(2);
                if (!newVersion.equals(existingVer)) {
                    String updated = matcher.replaceFirst("$1" + newVersion + "$3");
                    Files.write(tomlFile.toPath(), updated.getBytes(StandardCharsets.UTF_8));
                    info(project,
                            "ℹ️ [Version Catalog] " + tomlFile.getName() + "의 '" + versionKey + "' 버전을 " + existingVer
                                    + " -> " + newVersion + " 으로 자동 동기화했습니다.",
                            "ℹ️ [Version Catalog] Synced '" + versionKey + "' version in " + tomlFile.getName()
                                    + ": " + existingVer + " -> " + newVersion);
                }
            }
        } catch (Exception e) {
            warn(project,
                    "⚠️ [Version Catalog] " + tomlFile.getName() + " 동기화 실패: " + e.getMessage(),
                    "⚠️ [Version Catalog] Failed to sync " + tomlFile.getName() + ": " + e.getMessage());
        }
    }

    /**
     * Resolves the Version Catalog TOML file to use.
     * <p>
     * If {@code customTomlPath} is non-null, it is converted to a {@link File}
     * ({@link File}, {@link java.nio.file.Path}, and {@link String} are all supported).
     * Otherwise, falls back to {@link #findVersionCatalogFile(Project)} which searches
     * standard Gradle convention paths.
     * </p>
     *
     * @param project        Gradle project for logging and path resolution
     * @param customTomlPath Custom path (File / Path / String) or {@code null}
     * @return Resolved {@link File}, or {@code null} if not found
     */
    private static File resolveVersionCatalogFile(Project project, Object customTomlPath) {
        if (customTomlPath == null) {
            return findVersionCatalogFile(project);
        }
        if (customTomlPath instanceof File) {
            return (File) customTomlPath;
        }
        if (customTomlPath instanceof java.nio.file.Path) {
            return ((java.nio.file.Path) customTomlPath).toFile();
        }
        if (customTomlPath instanceof String) {
            String pathStr = (String) customTomlPath;
            File f = new File(pathStr);
            // 절대 경로가 아닌 경우 프로젝트 rootDir 기준으로 해석
            return f.isAbsolute() ? f : new File(project.getRootDir(), pathStr);
        }
        warn(project,
                "⚠️ [Version Catalog] 지원하지 않는 customTomlPath 타입: " + customTomlPath.getClass().getName(),
                "⚠️ [Version Catalog] Unsupported customTomlPath type: " + customTomlPath.getClass().getName());
        return null;
    }

    private static File findVersionCatalogFile(Project project) {
        // 1. 현재 프로젝트 rootDir
        File toml = new File(project.getRootDir(), "gradle/libs.versions.toml");
        if (toml.exists()) {
            return toml;
        }

        // 2. 현재 프로젝트 projectDir
        toml = new File(project.getProjectDir(), "gradle/libs.versions.toml");
        if (toml.exists()) {
            return toml;
        }

        // 3. 상위 디렉터리 (Composite Build / includeBuild 인 경우 부모 저장소의 gradle/libs.versions.toml 탐색)
        File parent = project.getRootDir().getParentFile();
        if (parent != null) {
            toml = new File(parent, "gradle/libs.versions.toml");
            if (toml.exists()) {
                return toml;
            }

            File grandParent = parent.getParentFile();
            if (grandParent != null) {
                toml = new File(grandParent, "gradle/libs.versions.toml");
                if (toml.exists()) {
                    return toml;
                }
            }
        }
        return null;
    }

    /** 배포본에 따라가지 않는 의존성({@code compileOnly} 등)을 안내 표의 줄로 모은다 */
    private static List<String> collectDependencies(Project project) {
        List<String> depLines = new ArrayList<>();
        String[] targets = { "compileOnly", "compileOnlyApi", "provided" };

        for (String target : targets) {
            org.gradle.api.artifacts.Configuration config = project.getConfigurations().findByName(target);
            if (config == null)
                continue;

            for (Dependency dep : config.getDependencies()) {
                String g = dep.getGroup();
                String n = dep.getName();
                String v = dep.getVersion();
                if (n == null || "unspecified".equals(n))
                    continue;

                String line = "| `" + (g != null ? g + ":" + n : n) + "` | " + (v != null ? v : "-") + " |";
                if (!depLines.contains(line))
                    depLines.add(line);
            }
        }
        return depLines;
    }
}
