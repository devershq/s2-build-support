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

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.gradle.api.JavaVersion;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Dependency;
import org.gradle.api.artifacts.ResolvedArtifact;
import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.artifacts.result.ResolvedArtifactResult;
import org.gradle.api.file.DuplicatesStrategy;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.tasks.Copy;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.javadoc.Javadoc;
import org.gradle.external.javadoc.JavadocMemberLevel;
import org.gradle.external.javadoc.StandardJavadocDocletOptions;

/**
 * Common build utility class for S2 projects.
 * <p>
 * This utility encapsulates complex build logic used in {@code build.gradle} files
 * into reusable Java code. It manages versioning, dependency injection, packaging
 * strategies (Standard vs Shaded), and README documentation updates.
 * </p>
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * S2 프로젝트 빌드 관련 공통 유틸리티 클래스입니다.
 * <p>
 * {@code build.gradle}에서 사용하는 복잡한 빌드 로직을 Java 코드로 캡슐화하여 재사용성과 유지보수성을
 * 높이는 핵심 유틸리티입니다. 버전 관리, 동적 의존성 주입, 패키징 전략(Standard vs Shaded),
 * 그리고 README 자동 업데이트 기능을 포함합니다.
 * </p>
 *
 * <b>Packaging Strategies (패키징 전략)</b>
 *
 * <p>
 * <b>⭐ 어떤 전략이 적용될지는 딱 두 가지 조건의 조합으로만 결정된다:</b>
 * <br>(A) {@code com.gradleup.shadow}(또는 {@code com.github.johnrengelman.shadow}) 플러그인이 적용되어 있는가
 * <br>(B) {@code ext.shadedPackagePrefix}가 비어있지 않은 문자열로 설정되어 있는가
 * <br>
 * <b>(A)와 (B)가 모두 참일 때만</b> Shadow 플러그인이 실제로 패키징에 관여한다({@link #configureShadowIntegration}).
 * 이 중 하나라도 거짓이면(Shadow 플러그인만 적용하고 prefix를 안 주는 경우 포함) 아래 표의 1/3번 경로로
 * 조용히 폴백된다 — 이 경우 {@code shadowJar} 태스크는 Shadow 플러그인에 의해 등록만 될 뿐, 이 클래스가
 * 관리하는 {@code assemble}/{@code publish} 파이프라인과는 무관하게 방치된다(수동으로
 * {@code ./gradlew shadowJar}를 실행하면 Shadow 플러그인 자체 기본 동작으로 동작은 하지만, 이 클래스가
 * 보장하는 relocation/의존성 규칙은 적용되지 않는다).
 * <br>
 * 빌드(assemble/build 등) vs 배포(publish 계열) 여부는 실행 중인 Gradle 태스크 이름으로 자동 판별되며,
 * 같은 {@code shadedPackagePrefix} 설정이 두 경우 모두에 동시에 적용된다(즉 "빌드용/배포용"을 따로 켜고
 * 끌 수는 없고, 하나의 스위치로 두 산출물의 형태가 함께 바뀐다).
 * </p>
 *
 * <b>1. Publishing (Standard) - (A) 또는 (B) 중 하나라도 미충족 시</b>
 * <ul>
 * <li>결과물: Standard JAR (일반 {@code jar} 태스크 결과물. Shadow 플러그인 미관여)</li>
 * <li>특징: 의존성을 포함하지 않음. POM을 통해 api(compile), implementation(runtime) 전이.</li>
 * </ul>
 *
 * <b>2. Publishing (Shaded) - (A)와 (B) 모두 충족 시</b>
 * <ul>
 * <li>결과물: Shaded JAR ({@code shadowJar} 태스크 결과물이 Publication 아티팩트로 사용됨)</li>
 * <li>특징: implementation/runtimeOnly 의존성을 Relocate하여 JAR에 포함.</li>
 * <li>전이: api는 JAR에서 제외하고 POM에 compile 스코프로 주입. implementation은 POM에서 제거.</li>
 * </ul>
 *
 * <b>3. Build (Fat JAR) - (A) 또는 (B) 중 하나라도 미충족 시</b>
 * <ul>
 * <li>결과물: Fat JAR (일반 {@code jar} 태스크에 runtimeClasspath를 zipTree로 직접 병합. Shadow 플러그인 미관여 —
 * Shadow 플러그인이 없어도 동작함)</li>
 * <li>특징: Relocation 없이 모든 의존성을 JAR에 포함.</li>
 * </ul>
 *
 * <b>4. Build (Relocated Fat JAR) - (A)와 (B) 모두 충족 시</b>
 * <ul>
 * <li>결과물: Fat JAR with Relocation ({@code shadowJar} 태스크 결과물)</li>
 * <li>특징: 모든 의존성(api 포함)을 JAR에 포함하되, api를 제외한 나머지만 지정된 패키지로 Relocate.</li>
 * </ul>
 *
 * <b>🔗 의존성 전이 및 패키징 규칙 (Dependency Rules)</b>
 * <ul>
 * <li><b>api</b>: 라이브러리 공개 인터페이스에 노출되는 의존성.
 * <ul>
 * <li>Standard: POM에 'compile' 스코프로 유지됨.</li>
 * <li>Shaded: JAR에서는 제외되나, POM에 'compile' 스코프로 수동 주입되어 전이됨.</li>
 * </ul>
 * </li>
 * <li><b>implementation</b>: 내부 구현 전용 의존성.
 * <ul>
 * <li>Standard: POM에 'runtime' 스코프로 유지됨.</li>
 * <li>Shaded: JAR에 포함(Relocate)되며, POM에서는 제거됨 (전이 차단).</li>
 * </ul>
 * </li>
 * <li><b>compileOnly / compileOnlyApi / provided</b>: 빌드 시에만 필요하거나 런타임에 별도로 제공됨.
 * <ul>
 * <li>Standard and Shaded: JAR와 POM 모두에서 제외됨.</li>
 * <li>특이사항: S2BuildUtils에 의해 README.md의 'Manual Setup' 권장 목록에 포함될 수 있음.</li>
 * </ul>
 * </li>
 * <li><b>runtimeOnly</b>: 실행 시에만 필요한 의존성.
 * <ul>
 * <li>Standard: POM에 'runtime' 스코프로 유지됨.</li>
 * <li>Shaded: JAR에 포함(Relocate)되며, POM에서는 제거됨.</li>
 * </ul>
 * </li>
 * </ul>
 *
 * @author devers2
 * @version 1.5
 * @since 1.0
 */
public class S2BuildUtils {

    // ANSI Color Constants for Terminal Output
    private static final String ANSI_RESET = "\u001B[0m";
    private static final String ANSI_CYAN = "\u001B[36m";
    private static final String ANSI_YELLOW = "\u001B[33m";
    private static final String ANSI_RED = "\u001B[31m";

    /**
     * Checks if the current locale is Korean.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 현재 로케일이 한국어인지 여부를 확인합니다.
     *
     * @return true if Korean, false otherwise | 한국어인 경우 true
     */
    public static boolean isKorean() {
        return java.util.Locale.getDefault().getLanguage().equals(Locale.KOREAN.getLanguage());
    }

    /**
     * Prints an info message in the appropriate language based on the locale.
     *
     * @param project   Gradle project | Gradle 프로젝트
     * @param koMessage Korean message | 한글 메시지
     * @param enMessage English message | 영문 메시지
     */
    public static void info(Project project, String koMessage, String enMessage) {
        project.getLogger().lifecycle(isKorean() ? koMessage : enMessage);
    }

    /**
     * Prints a warning message in the appropriate language based on the locale.
     *
     * @param project   Gradle project | Gradle 프로젝트
     * @param koMessage Korean message | 한글 메시지
     * @param enMessage English message | 영문 메시지
     */
    public static void warn(Project project, String koMessage, String enMessage) {
        project.getLogger().warn(ANSI_YELLOW + (isKorean() ? koMessage : enMessage) + ANSI_RESET);
    }

    /**
     * Prints an error message in the appropriate language based on the locale.
     *
     * @param project   Gradle project | Gradle 프로젝트
     * @param koMessage Korean message | 한글 메시지
     * @param enMessage English message | 영문 메시지
     */
    public static void error(Project project, String koMessage, String enMessage) {
        project.getLogger().error(ANSI_RED + (isKorean() ? koMessage : enMessage) + ANSI_RESET);
    }

    /**
     * Looks up a build setting without Gradle's implicit lookup in parent projects (deprecated, an error in Gradle 10):
     * the project's own extra properties, then the root project's, then Gradle properties ({@code gradle.properties},
     * {@code -P}).
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 빌드 설정 값을 찾습니다. Gradle 의 부모 프로젝트 암묵 조회(Gradle 10 에서 오류)를 쓰지 않고, 자기 프로젝트의 extra 속성 → 루트 프로젝트의
     * extra 속성 → Gradle 속성({@code gradle.properties}, {@code -P}) 순으로 찾습니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @param key     Setting name | 설정 이름
     * @return The value, or null | 값, 없으면 null
     */
    static Object setting(Project project, String key) {
        var own = project.getExtensions().getExtraProperties();
        if (own.has(key)) {
            return own.get(key);
        }
        var root = project.getRootProject().getExtensions().getExtraProperties();
        if (root.has(key)) {
            return root.get(key);
        }
        return project.getProviders().gradleProperty(key).getOrNull();
    }

    /** Whether a setting is {@code true} (a Boolean or the text "true") | 설정이 true 인지 (Boolean 또는 "true") */
    static boolean isTrue(Object value) {
        return Boolean.TRUE.equals(value) || (value instanceof String text && Boolean.parseBoolean(text.trim()));
    }

    /** The {@code shadedPackagePrefix} setting, or null when unset or blank | 설정값, 없거나 비어 있으면 null */
    static String shadedPackagePrefix(Project project) {
        Object prefix = setting(project, "shadedPackagePrefix");
        return prefix == null || prefix.toString().isBlank() ? null : prefix.toString().trim();
    }

    // ========================================================================
    // 프로젝트 통합 설정 메서드 (Unified Configuration)
    // ========================================================================

    /**
     * Unified configuration method that performs all project settings in the correct order.
     * <p>
     * Execution Order:
     * <ol>
     * <li><b>Dynamic Dependency Injection:</b> Adds the dependencies of active features (to their {@code configuration},
     * {@code implementation} by default).</li>
     * <li><b>Source File Toggling:</b> Switches between {@code .java} and {@code .java.txt} based on feature flags.</li>
     * <li><b>Packaging Setup:</b> Configures JAR and Shadow JAR tasks.</li>
     * <li><b>README Update:</b> Synchronizes version and dependency documentation.</li>
     * <li><b>Central Portal Publishing:</b> Replaces the upload to the {@code CentralPortal} repository with a Zip
     * bundle upload ({@link #configureCentralPortalPublishing(Project)}).</li>
     * </ol>
     *
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 프로젝트의 모든 설정을 올바른 순서로 수행하는 통합 메서드입니다.
     * <p>
     * 실행 순서:
     * <ol>
     * <li><b>동적 의존성 주입:</b> 활성화된 기능의 의존성을 추가합니다({@code configuration} 지정값, 기본 {@code implementation}).</li>
     * <li><b>소스 파일 토글:</b> 기능 플래그에 따라 {@code .java}와 {@code .java.txt} 파일을 전환합니다.</li>
     * <li><b>패키징 설정:</b> JAR 및 Shadow JAR 태스크를 구성합니다.</li>
     * <li><b>README 업데이트:</b> 버전 및 의존성 가이드를 동기화합니다.</li>
     * <li><b>Central Portal 배포:</b> {@code CentralPortal} 리포지토리 업로드를 Zip 번들 업로드로 바꿉니다
     * ({@link #configureCentralPortalPublishing(Project)}).</li>
     * </ol>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void configureProject(Project project) {
        // 모든 의존성 정의가 완료된 후 실행하기 위해 afterEvaluate 사용
        project.afterEvaluate(p -> {
            // 추가할 Variant ID 목록
            Set<String> variantIds = new HashSet<>();
            // 추가할 소스 목록
            Set<String> extraSources = new HashSet<>();
            // 제외할 소스 목록
            Set<String> excludedSources = new HashSet<>();
            // 추가할 의존성 목록
            Map<String, String> extraDependencyMap = new HashMap<>();
            // 추가할 라이선스 목록
            Set<String> extraLicenses = new HashSet<>();

            analyzeDynamicSourceInfo(project, variantIds, extraSources, excludedSources, extraDependencyMap,
                    extraLicenses);

            // 1. 동적 의존성 주입 (Dynamic Dependency Injection) 및 추가 파일/variantId 정보 수집
            injectDynamicDependencies(p, extraDependencyMap);

            // 2. 추가/제외 소스 파일 토글
            performSourceToggle(p, extraSources, excludedSources);

            // 3. 패키징 및 빌드 설정 (경로 자동 계산 포함)
            // ext.skipPackaging = true인 프로젝트는 패키징 스킵
            if (!isTrue(setting(p, "skipPackaging"))) {
                configurePackaging(p, extraSources, excludedSources, extraLicenses);
            }

            // 4. README 파일 버전 & 의존성 가이드 업데이트 (README.md 및 README.*.md 다국어 파일 모두 지원)
            updateReadmeWithVersionAndDependencies(p);

            // 5. Central Portal 배포 설정 (Hijack Task)
            configureCentralPortalPublishing(p);
        });
    }

    /**
     * Analyzes feature flags and resolves dynamic source, dependency, and license info.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Variant ID, 추가 소스, 제외 소스 정보 등을 분석하여 동적 설정을 수립합니다.
     *
     * @param project            The Gradle project instance | Gradle 프로젝트 객체
     * @param variantIds         List of variant IDs to add | 추가할 Variant ID 목록
     * @param extraSources       List of extra sources to add | 추가할 소스 목록
     * @param excludedSources    List of sources to exclude | 제외할 소스 목록
     * @param extraDependencyMap Map of dependencies to add | 추가할 의존성 목록
     * @param extraLicenses      List of licenses to add | 추가할 라이선스 목록
     */
    @SuppressWarnings("unchecked")
    private static void analyzeDynamicSourceInfo(Project project, Set<String> variantIds, Set<String> extraSources,
            Set<String> excludedSources, Map<String, String> extraDependencyMap, Set<String> extraLicenses) {
        Object activeFeaturesObj = setting(project, "activeFeatures");
        Object dynamicSourceInfoMapObj = setting(project, "dynamicSourceInfoMap");
        Object excludedSourcesObj = setting(project, "excludedSources");

        Set<String> activeFeatures = new HashSet<>();
        Optional.ofNullable(activeFeaturesObj)
                .filter(Collection.class::isInstance)
                .map(obj -> (Collection<?>) obj)
                .ifPresent(
                        col -> col.stream()
                                .filter(Objects::nonNull)
                                .map(String::valueOf)
                                .filter(s -> !s.isBlank())
                                .forEach(activeFeatures::add));

        if (dynamicSourceInfoMapObj instanceof Map) {
            Map<String, ?> dynamicSourceInfoMap = (Map<String, ?>) dynamicSourceInfoMapObj;
            for (String key : dynamicSourceInfoMap.keySet()) {
                Object dynamicSourceInfoObj = dynamicSourceInfoMap.get(key);
                if (dynamicSourceInfoObj instanceof Map) {
                    Map<String, ?> dynamicSourceInfo = (Map<String, ?>) dynamicSourceInfoObj;
                    if (activeFeatures.contains(key)) {
                        Optional.ofNullable(dynamicSourceInfo.get("variantId"))
                                .map(String.class::cast)
                                .ifPresent(variantIds::add);

                        Optional.ofNullable(dynamicSourceInfo.get("sources"))
                                .map(val -> (Collection<String>) val)
                                .ifPresent(extraSources::addAll);

                        Optional.ofNullable(dynamicSourceInfo.get("licenses"))
                                .map(val -> (Collection<String>) val)
                                .ifPresent(extraLicenses::addAll);

                        Optional.ofNullable(dynamicSourceInfo.get("dependencies"))
                                .map(val -> (List<Map<String, String>>) val)
                                .ifPresent(
                                        dependencies -> dependencies.stream()
                                                .filter(Objects::nonNull)
                                                .forEach(dependency -> {
                                                    String group = dependency.get("group");
                                                    String name = dependency.get("name");

                                                    if (group != null && !group.isBlank() && name != null
                                                            && !name.isBlank()) {
                                                        String version = dependency.get("version");
                                                        String config = dependency.getOrDefault("configuration",
                                                                "implementation");

                                                        // 2. 버전 유무에 따른 notation 생성
                                                        String notation = (version != null && !version.isBlank())
                                                                ? group + ":" + name + ":" + version
                                                                : group + ":" + name;

                                                        extraDependencyMap.put(notation, config);
                                                    }
                                                }));
                    } else {
                        Optional.ofNullable(dynamicSourceInfo.get("sources"))
                                .map(val -> (Collection<String>) val)
                                .ifPresent(
                                        sources -> sources.stream()
                                                .filter(Objects::nonNull)
                                                .map(String::valueOf)
                                                .filter(source -> !source.isBlank())
                                                .map(source -> source + ".txt")
                                                .forEach(excludedSources::add));
                    }
                }
            }
        }

        Optional.ofNullable(excludedSourcesObj)
                .map(val -> (Collection<String>) val)
                .ifPresent(
                        sources -> sources.stream()
                                .filter(Objects::nonNull)
                                .map(String::valueOf)
                                .filter(source -> !source.isBlank())
                                .forEach(excludedSources::add));
    }

    /**
     * Implementation of dynamic dependency injection based on active features.
     *
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * activeFeatures 및 dynamicSourceInfo 기반 의존성 주입 구현부입니다.
     *
     * @param project            The Gradle project instance | Gradle 프로젝트 객체
     * @param extraDependencyMap Map of dependencies to be added | 추가할 의존성 맵 데이터
     */
    private static void injectDynamicDependencies(Project project, Map<String, String> extraDependencyMap) {
        for (String notation : extraDependencyMap.keySet()) {
            String config = extraDependencyMap.get(notation);
            try {
                project.getDependencies().add(config, notation);
                info(project, "   ➕ 의존성 추가 [" + config + "]: " + notation,
                        "   ➕ Adding dependency [" + config + "]: " + notation);
            } catch (Exception e) {
                warn(project, "   ⚠️ 의존성 추가 실패: " + notation + " -> " + e.getMessage(),
                        "   ⚠️ Failed to add dependency: " + notation + " -> " + e.getMessage());
            }
        }
    }

    /**
     * Toggles source file availability between {@code .java} and {@code .java.txt}.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 소스 파일 토글을 수행합니다 (.java <-> .java.txt).
     * <p>
     * 초기화 단계에서 실행되며, 활성화된 기능 여부에 따라 실제 소스 파일로 사용할지 텍스트로 보관할지 파일명을 변경합니다.
     * </p>
     *
     * @param project         The Gradle project instance | Gradle 프로젝트 객체
     * @param extraSources    List of extra sources to enable | 활성화된 추가 소스 목록
     * @param excludedSources List of sources to exclude | 제외할 소스 목록
     */
    private static void performSourceToggle(Project project, Set<String> extraSources, Set<String> excludedSources) {
        if (extraSources.isEmpty() && excludedSources.isEmpty()) {
            return;
        }

        String javaSourceRoot = java.util.Objects.toString(project.getRootProject().findProperty("JAVA_SRC_ROOT"), null);
        if (javaSourceRoot == null || javaSourceRoot.isBlank()) {
            warn(
                    project,
                    "⚠️ [소스 토글] 'JAVA_SRC_ROOT' 속성이 설정되지 않아 소스 파일 토글(.java <-> .java.txt)을 건너뜁니다.",
                    "⚠️ [Source Toggle] 'JAVA_SRC_ROOT' property is not set. Skipping source file toggle (.java <-> .java.txt).");
            return;
        }

        javaSourceRoot = javaSourceRoot.trim();
        if (!javaSourceRoot.endsWith("/")) {
            javaSourceRoot += "/";
        }

        for (String extraSource : extraSources) {
            if (extraSource == null || extraSource.isBlank()) {
                continue;
            }
            String cleanSource = extraSource.trim();
            if (cleanSource.startsWith("/")) {
                cleanSource = cleanSource.substring(1);
            }
            String fullPathBase = javaSourceRoot + cleanSource;
            if (fullPathBase.endsWith(".txt")) {
                fullPathBase = fullPathBase.substring(0, fullPathBase.length() - 4);
            }

            toggleSource(project, project.file(fullPathBase + ".txt"), project.file(fullPathBase));
        }

        for (String excludedSource : excludedSources) {
            if (excludedSource == null || excludedSource.isBlank()) {
                continue;
            }
            String cleanExcluded = excludedSource.trim();
            if (cleanExcluded.startsWith("/")) {
                cleanExcluded = cleanExcluded.substring(1);
            }
            String fullPathBase = javaSourceRoot + cleanExcluded;
            if (fullPathBase.endsWith(".txt")) {
                fullPathBase = fullPathBase.substring(0, fullPathBase.length() - 4);
            }

            toggleSource(project, project.file(fullPathBase), project.file(fullPathBase + ".txt"));
        }
    }

    /**
     * Renames {@code from} to {@code to} when {@code from} exists, never over an existing {@code to}: if both exist (for
     * example after a checkout), neither is touched and a warning tells which one to remove.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@code from}이 있으면 {@code to}로 이름을 바꿉니다. {@code to}가 이미 있으면 덮어쓰지 않습니다. 둘 다 있으면(예: 체크아웃 직후) 아무것도
     * 바꾸지 않고 어느 쪽을 지울지 경고합니다 (리눅스의 rename 은 대상 파일을 조용히 덮어써 수정한 소스를 잃을 수 있음).
     *
     * @return true when renamed | 이름을 바꿨으면 true
     */
    static boolean toggleSource(Project project, File from, File to) {
        if (!from.exists()) {
            return false;
        }
        if (to.exists()) {
            warn(project,
                    "⚠️ [소스 토글] " + from.getName() + " 와 " + to.getName() + " 가 함께 있어 바꾸지 않습니다. 필요 없는 쪽을 지우십시오: "
                            + from.getParent(),
                    "⚠️ [Source Toggle] Both " + from.getName() + " and " + to.getName()
                            + " exist; leaving them as they are. Remove the one you do not need: " + from.getParent());
            return false;
        }
        if (!from.renameTo(to)) {
            warn(project, "⚠️ [소스 토글] 이름을 바꾸지 못했습니다: " + from + " -> " + to.getName(),
                    "⚠️ [Source Toggle] Could not rename " + from + " -> " + to.getName());
            return false;
        }
        return true;
    }

    /**
     * Unified configuration for JAR and distribution packaging.
     * <p>
     * If the {@code com.gradleup.shadow} plugin is applied, it automatically configures
     * Shadow JAR generation where {@code implementation} and {@code runtimeOnly}
     * dependencies are relocated.
     * </p>
     *
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * JAR 및 배포 패키지 통합 설정입니다.
     * <p>
     * 소비자 프로젝트에서 {@code com.gradleup.shadow} 플러그인이 적용된 경우, 자동으로
     * Shadow JAR를 생성하도록 구성하며 {@code implementation} 및 {@code runtimeOnly}
     * 의존성은 relocate 처리됩니다.
     * </p>
     *
     * @param project         The Gradle project instance | Gradle 프로젝트 객체
     * @param extraSources    Paths to be included in the artifact | 포함할 추가 파일 경로 목록
     * @param excludedSources Paths to be excluded from compilation/javadoc | 제외할 소스 경로 목록
     * @param extraLicenses   Paths to additional license files | 포함할 추가 라이선스 파일 경로 목록
     */
    public static void configurePackaging(Project project, Set<String> extraSources, Set<String> excludedSources,
            Set<String> extraLicenses) {
        project.getLogger().debug("[Packaging] {} extraSources: {}", project.getName(), extraSources);

        // 0. 소스 및 Javadoc 설정 통합 처리
        applySourceSettings(project, excludedSources);

        // ========================================================================
        // 1. Shadow 플러그인 사용 여부 확인 및 적용
        // ========================================================================
        boolean useShadow = notifyShadowPluginStatus(project);

        final String archiveBaseName = getArchiveBaseName(project);
        final String version = project.getVersion().toString();

        /*
         * ========================================================================
         * 2. Standard JAR 태스크 등록 (배포 전용)
         * ========================================================================
         * [목적]
         * - Standard JAR (의존성 분리) 태스크를 등록 — 실제 배포 아티팩트는 아니고, fixMetadataGeneration 이
         *   메타데이터 생성 순서 보장용으로 참조함 (registerStandardJarTask Javadoc 참고)
         * - registerStandardJarTask 헬퍼 메서드 재사용
         */
        registerStandardJarTask(project, archiveBaseName, version, extraLicenses);

        // configurePublications is now called within afterEvaluate to ensure all plugins are loaded.

        /*
         * ========================================================================
         * 4. 빌드/배포 모드 및 태스크 분석
         * ========================================================================
         */
        List<String> taskNames = project.getGradle().getStartParameter().getTaskNames();
        // 'publish'가 포함된 태스크(publishing)인지 확인 (단순 메타데이터 생성 제외)
        boolean isAnyPublish = taskNames.stream().anyMatch(name -> {
            String lowerName = name.toLowerCase();
            return lowerName.contains("publish") && !lowerName.contains("metadata");
        });

        // 'build', 'assemble', 'shadow' 등 빌드 태스크 확인
        boolean isBuildTask = taskNames.stream().anyMatch(name -> {
            String lowerName = name.toLowerCase();
            return lowerName.contains("build") || lowerName.contains("assemble") || lowerName.contains("shadow");
        });

        /*
         * ========================================================================
         * 5. 패키징 모드별 설정 (Shadow vs Standard)
         * ========================================================================
         */

        final Set<String> combinedExtraFiles = Optional.ofNullable(extraLicenses)
                .map(HashSet::new)
                .orElseGet(HashSet::new);

        // Shadow 기능 활성화 여부 판단 (Publishing 모드에서의 조건부 활성화)
        // Publishing: Shadow 플러그인 + shadedPackagePrefix 필수
        // Build: Shadow 플러그인만 있으면 활성화
        boolean enableShadowIntegration = false;
        if (useShadow) {
            // Shadow 기능(Fat JAR/Relocation)은 shadedPackagePrefix가 설정된 경우에만 활성화
            enableShadowIntegration = shadedPackagePrefix(project) != null;
        }

        if (enableShadowIntegration) {
            // [Shadow 모드] Fat JAR 생성 및 Publish 연동
            // 타이밍 이슈 해결을 위해 내부에서 afterEvaluate를 사용하며, 이 리스너 안에서 라이선스를 재수집
            configureShadowIntegration(project, isBuildTask, isAnyPublish, archiveBaseName, version,
                    combinedExtraFiles);
        } else {
            // [Standard 모드] 기본 JAR 생성 (Fat JAR 선택적 생성)
            configureStandardMode(project, isAnyPublish, version, combinedExtraFiles);
        }

        /*
         * ========================================================================
         * 6. 배포 패키지 생성 (Distributions)
         * ========================================================================
         * - 라이선스 파일 + JAR + 의존성을 포함한 ZIP 패키지 생성
         * - 'Gradle > Tasks > distribution > distZip' 실행 시 생성됨
         */
        configureDistributions(project, extraLicenses);

        /*
         * ========================================================================
         * 7. 메타데이터 생성 및 스마트 배포 전략 설정
         * ========================================================================
         * [afterEvaluate 사용]
         * - Publishing 설정을 보완하고 태스크 의존성을 교정하기 위해 모든 평가가 끝난 후 실행
         */
        // 1. 메타데이터 생성 및 스마트 배포 전략 설정
        fixMetadataGeneration(project);
        MavenPublishStrategy.configureSmartPublishing(project);

        // 2. 배포 설정 (Maven Publication 등록)
        // Publishing에서 Shadow 사용 여부를 결정 (plugin 존재 && prefix 설정 존재)
        boolean enableShadowPub = useShadow && shadedPackagePrefix(project) != null;
        configurePublications(project, enableShadowPub, archiveBaseName);

        // 3. Shadow 사용 시 publishing 설정 (아티팩트 교체 등)
        if (enableShadowPub) {
            configurePublishingForShadow(project);
        }
    }

    /**
     * Returns a list of source file paths (.txt) for disabled features.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 비활성화된 기능의 소스 파일 경로(.txt) 목록을 반환합니다.
     *
     * @param dynamicSourceInfo Dynamic source configuration info | 동적 소스 설정 정보 (Map&lt;기능명, Map&lt;설정, 값&gt;&gt;)
     * @param activeSources     List of active extra sources | 활성화된 추가 소스 목록
     * @return List of source file paths to exclude | 제외할 소스 파일 경로 목록
     */
    public static Set<String> resolveExcludedPaths(Map<String, Map<String, Object>> dynamicSourceInfo,
            Set<String> activeSources) {
        Set<String> excludedPaths = new LinkedHashSet<>();

        if (dynamicSourceInfo == null) {
            return excludedPaths;
        }

        for (String featureName : dynamicSourceInfo.keySet()) {
            // 활성화되지 않은 기능인 경우
            if (activeSources == null || !activeSources.contains(featureName)) {
                Map<String, Object> config = dynamicSourceInfo.get(featureName);
                if (config != null) {
                    Object sourcesObj = config.get("sources");
                    if (sourcesObj instanceof Collection) {
                        for (Object source : (Collection<?>) sourcesObj) {
                            // 제외 목록에는 항상 .txt 확장자가 붙은 경로를 추가 (jar 제외용)
                            excludedPaths.add(String.valueOf(source) + ".txt");
                        }
                    }
                }
            }
        }
        return excludedPaths;
    }

    /**
     * Rewrites the Servlet imports of the Java sources under {@code javaSourceRoot} to the given namespace:
     * {@code javax.servlet} to {@code jakarta.servlet} when {@code toJakarta} is {@code true}, the other way round
     * otherwise. Only {@code import} and {@code import static} lines change; fully qualified names in code are left as
     * they are. Files without a change are not written, and line endings are kept.
     * <p>
     * The direction is given by the caller because it cannot be told from the Java version: a {@code javax} project
     * can run on Java 17, and {@code jakarta.servlet} works on Java 8.
     * </p>
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@code javaSourceRoot} 아래 Java 소스의 Servlet import 를 지정한 쪽으로 바꿉니다: {@code toJakarta} 가 {@code true} 면
     * {@code javax.servlet} → {@code jakarta.servlet}, 아니면 반대로. {@code import}·{@code import static} 줄만 바꾸고 코드 안의 전체
     * 이름 참조는 그대로 둡니다. 바뀌지 않은 파일은 쓰지 않으며 줄바꿈을 유지합니다.
     * <p>
     * 방향은 호출하는 쪽이 정합니다. Java 버전으로는 알 수 없기 때문입니다({@code javax} 프로젝트도 Java 17 에서 돌고,
     * {@code jakarta.servlet} 은 Java 8 에서도 씀).
     * </p>
     *
     * @param project        The Gradle project instance | Gradle 프로젝트 객체
     * @param javaSourceRoot Java source root path | Java 소스 루트 경로
     * @param toJakarta      {@code true} for {@code jakarta.servlet}, {@code false} for {@code javax.servlet} | {@code true} 면
     *                       {@code jakarta.servlet}, {@code false} 면 {@code javax.servlet} 으로
     */
    public static void updateServletImports(Project project, String javaSourceRoot, boolean toJakarta) {
        File sourceDir = project.file(javaSourceRoot);
        if (!sourceDir.exists()) {
            return;
        }

        String fromPackage = toJakarta ? "javax.servlet" : "jakarta.servlet";
        String toPackage = toJakarta ? "jakarta.servlet" : "javax.servlet";
        // 줄 맨 앞의 import / import static 만 대상으로 한다 (코드·주석 안의 같은 문자열은 건드리지 않음)
        Pattern importPattern = Pattern.compile("(?m)^([ \\t]*import[ \\t]+(?:static[ \\t]+)?)" + Pattern.quote(fromPackage) + "\\.");

        processFiles(sourceDir, file -> {
            if (!file.getName().endsWith(".java")) {
                return;
            }

            try {
                java.nio.file.Path path = file.toPath();
                String content = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
                if (!content.contains(fromPackage)) {
                    return;
                }

                String updated = importPattern.matcher(content).replaceAll("$1" + toPackage + ".");
                if (!content.equals(updated)) {
                    Files.write(path, updated.getBytes(StandardCharsets.UTF_8));
                    info(project,
                            "🔄 [서블릿 임포트] " + file.getName() + " 업데이트 완료 (" + fromPackage + " → " + toPackage + ")",
                            "🔄 [Servlet Import] Updated " + file.getName() + " (" + fromPackage + " → " + toPackage + ")");
                }
            } catch (IOException e) {
                error(project, "❌ [서블릿 임포트] " + file.getName() + " 업데이트 실패: " + e.getMessage(),
                        "❌ [Servlet Import] Failed to update " + file.getName() + ": " + e.getMessage());
            }
        });
    }

    /**
     * Updates the copyright year in source files.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 소스 파일의 저작권 연도를 현재 연도로 업데이트합니다.
     * <p>
     * 지정된 소스 디렉토리들을 순회하며 저작권 패턴을 찾아 최신 연도로 갱신합니다.
     * </p>
     *
     * @param project     The Gradle project instance | Gradle 프로젝트 객체
     * @param sourcePaths Array of source paths to inspect | 검사할 소스 경로 배열
     */
    public static void updateCopyright(Project project, String[] sourcePaths) {
        String currentYear = String.valueOf(java.time.Year.now().getValue());
        // 패턴: (Copyright (c) | Copyright | 저작권) 2020 - [연도] devers2
        java.util.regex.Pattern copyrightPattern = java.util.regex.Pattern
                .compile("(Copyright(?: \\(c\\))?|저작권) 2020 ?[-–] ?(\\d{4}) devers2");

        // 대상 확장자 목록
        Set<String> targetExtensions = new LinkedHashSet<>();
        targetExtensions.addAll(
                java.util.Arrays.asList(
                        // Java/Kotlin/Python/Groovy/Gradle/기타
                        "java", "kt", "kts", "groovy", "py", "gradle", "txt", "properties",
                        // JavaScript 관련 (표준 및 모듈 형식)
                        "js", "mjs", "cjs",
                        // CSS 관련 (표준 및 전처리기)
                        "css", "scss", "sass", "less",
                        // 문서/XML
                        "md", "xml", "yml", "yaml"));

        for (String sourcePath : sourcePaths) {
            File sourceDir = project.file(sourcePath);
            if (!sourceDir.exists()) {
                continue;
            }

            processFiles(sourceDir, file -> {
                String fileName = file.getName();
                String extension = getFileExtension(fileName);

                if (!targetExtensions.contains(extension)) {
                    return;
                }

                try {
                    java.nio.file.Path path = file.toPath();
                    String content = new String(java.nio.file.Files.readAllBytes(path),
                            java.nio.charset.StandardCharsets.UTF_8);
                    java.util.regex.Matcher matcher = copyrightPattern.matcher(content);

                    boolean found = false;
                    String updatedContent = content;

                    while (matcher.find()) {
                        String copyrightPrefix = matcher.group(1);
                        String oldYear = matcher.group(2);
                        if (!oldYear.equals(currentYear)) {
                            String newCopyrightString = copyrightPrefix + " 2020 - " + currentYear + " devers2";
                            updatedContent = updatedContent.replace(matcher.group(0), newCopyrightString);
                            found = true;
                        }
                    }

                    if (found && !content.equals(updatedContent)) {
                        java.nio.file.Files.write(path,
                                updatedContent.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        info(project, "©️  [저작권] " + fileName + " 업데이트 완료 (" + currentYear + "년으로 갱신)",
                                "©️  [Copyright] Updated " + fileName + " (Multiple occurrences or single updated to "
                                        + currentYear + ")");
                    }
                } catch (java.io.IOException e) {
                    error(project, "❌ [저작권] " + fileName + " 처리 실패: " + e.getMessage(),
                            "❌ [Copyright] Failed to process " + fileName + ": " + e.getMessage());
                }
            });
        }
    }

    /**
     * Updates version information in a specified file based on a template.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 지정된 파일의 버전 정보를 템플릿 기반으로 업데이트합니다.
     *
     * - 예: "Version: {{=version}} ({{=release-date}})"
     * - project.version이 파일에 기록된 기존 정보와 다를 때만 갱신한다.
     *
     * <p>
     * <b>Example Usage (in build.gradle):</b>
     * </p>
     *
     * <pre>{@code
     * // 1. build.gradle에서 다음과 같이 호출
     * io.github.devers2.buildsupport.S2BuildUtils.updateVersionInFile(project, "README.md", "### Version: {{=version}} ({{=release-date}})", project.version.toString());
     *
     * // 2. README.md 파일에 아래 내용이 있다고 가정:
     * // ### Version: 1.0.0 (2023-01-01)
     *
     * // 3. project.version = '1.1.0'으로 태스크 실행 후, README.md 내용은 아래와 같이 변경됨:
     * // ### Version: 1.1.0 (YYYY-MM-DD) // (여기서 YYYY-MM-DD는 현재 날짜)
     * }</pre>
     *
     * @param project         The Gradle project instance | Gradle 프로젝트 객체
     * @param filePath        Path to the file to update | 업데이트할 파일 경로
     * @param versionTemplate Version info template with placeholders | 버전 정보 템플릿 ({{=version}}, {{=release-date}} 포함 필수)
     * @param newVersion      The new version string | 적용할 새로운 버전 문자열
     */
    public static void updateVersionInFile(Project project, String filePath, String versionTemplate,
            String newVersion) {
        if (skipInIncludedBuild(project, filePath)) {
            return;
        }
        File targetFile = project.file(filePath);
        if (!targetFile.exists()) {
            error(project, "❌ [" + filePath + "] 프로젝트 루트에서 파일을 찾을 수 없습니다.",
                    "❌ [" + filePath + "] File not found in project root.");
            return;
        }

        try {
            String versionPlaceholder = "{{=version}}";
            String datePlaceholder = "{{=release-date}}";

            if (!versionTemplate.contains(versionPlaceholder) || !versionTemplate.contains(datePlaceholder)) {
                error(project, "❌ [" + filePath + "] versionTemplate은 {{=version}} 및 {{=release-date}}를 포함해야 합니다.",
                        "❌ [" + filePath + "] versionTemplate must contain {{=version}} and {{=release-date}}.");
                return;
            }

            // 1. 템플릿을 기반으로 검색할 정규식을 생성한다.
            // 플레이스홀더 순서를 기억하고, 각 부분을 정규식으로 변환한다.
            String tempTemplate = versionTemplate;
            List<String> placeholders = new ArrayList<>();
            Pattern p = Pattern.compile("(\\{\\{=version\\}\\}|\\{\\{=release-date\\}\\})");
            Matcher m = p.matcher(tempTemplate);
            while (m.find()) {
                placeholders.add(m.group(1));
            }

            String[] literals = tempTemplate.split("(\\{\\{=version\\}\\}|\\{\\{=release-date\\}\\})");
            StringBuilder regexBuilder = new StringBuilder();

            for (int i = 0; i < literals.length; i++) {
                if (!literals[i].isBlank()) {
                    regexBuilder.append(Pattern.quote(literals[i]));
                }
                if (i < placeholders.size()) {
                    String placeholder = placeholders.get(i);
                    if (placeholder.equals(versionPlaceholder)) {
                        regexBuilder.append("([\\w.-]+)"); // 버전 캡처 그룹
                    } else if (placeholder.equals(datePlaceholder)) {
                        regexBuilder.append("([\\d-]+)"); // 날짜 캡처 그룹
                    }
                }
            }
            String regex = regexBuilder.toString();

            java.nio.file.Path path = targetFile.toPath();
            String content = new String(java.nio.file.Files.readAllBytes(path),
                    java.nio.charset.StandardCharsets.UTF_8);
            String newDate = java.time.LocalDate.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd"));

            Pattern pattern = Pattern.compile(regex);
            Matcher matcher = pattern.matcher(content);

            if (!matcher.find()) {
                warn(project, "⚠️  [" + filePath + "] 템플릿에서 버전 패턴을 찾을 수 없습니다: " + versionTemplate,
                        "⚠️  [" + filePath + "] Could not find the version pattern from template: " + versionTemplate);
                return;
            }

            // 캡처 그룹 인덱스를 동적으로 할당한다.
            String existingVersion = "";
            String existingDate = "";
            int groupCount = 1;
            for (String placeholder : placeholders) {
                if (placeholder.equals(versionPlaceholder)) {
                    existingVersion = matcher.group(groupCount++);
                } else if (placeholder.equals(datePlaceholder)) {
                    existingDate = matcher.group(groupCount++);
                }
            }

            // 버전이 동일하면 업데이트를 건너뛴다.
            if (existingVersion.equals(newVersion)) {
                info(project, "ℹ️  [" + filePath + "] 버전이 변경되지 않았습니다 (" + newVersion + "). 업데이트를 건너뜁니다.",
                        "ℹ️  [" + filePath + "] Version is unchanged (" + newVersion + "). Skipping update.");
                return;
            }

            // 2. 템플릿에 실제 값을 채워 새 라인 생성
            String newLine = versionTemplate
                    .replace(versionPlaceholder, newVersion)
                    .replace(datePlaceholder, newDate);

            // 3. 내용 교체
            String updatedContent = matcher.replaceFirst(Matcher.quoteReplacement(newLine));

            if (!content.equals(updatedContent)) {
                java.nio.file.Files.write(path, updatedContent.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                info(project,
                        "📝 [" + filePath + "] 버전 업데이트 완료: " + existingVersion + " → " + newVersion + " (날짜: "
                                + existingDate + " → " + newDate + ")",
                        "📝 [" + filePath + "] Updated version: " + existingVersion + " → " + newVersion + " (Date: "
                                + existingDate + " → " + newDate + ")");
            }

        } catch (java.io.IOException e) {
            error(project, "❌ [" + filePath + "] 업데이트 실패: " + e.getMessage(),
                    "❌ [" + filePath + "] Failed to update: " + e.getMessage());
        }
    }

    // ========================================================================
    // JAR 관련 유틸리티 메서드
    // ========================================================================

    /**
     * Generates a JAR filename.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * JAR 파일 이름을 생성합니다.
     * <p>
     * 예: {@code s2-util-25.8-java8-pdf.jar}
     * </p>
     *
     * @param archivesName Archive base name | 아카이브 기본 이름 (예: s2-util)
     * @param version      Version | 버전 (예: 25.8)
     * @param classifier   Classifier | classifier (예: java8-pdf)
     * @return Full JAR filename | 전체 JAR 파일명
     */
    public static String getJarFileName(String archivesName, String version, String classifier) {
        StringBuilder sb = new StringBuilder(archivesName)
                .append("-")
                .append(version);

        if (classifier != null && !classifier.isBlank()) {
            sb.append("-").append(classifier);
        }

        return sb.append(".jar").toString();
    }

    // ========================================================================
    // Private 헬퍼 메서드
    // ========================================================================

    /**
     * 재귀적으로 디렉토리의 모든 파일을 순회하며 처리
     *
     * @param file          처리할 파일 또는 디렉토리
     * @param fileProcessor 각 파일에 적용할 처리 로직
     */
    private static void processFiles(File file, java.util.function.Consumer<File> fileProcessor) {
        if (file == null || !file.exists()) {
            return;
        }

        if (file.isDirectory()) {
            File[] files = file.listFiles();
            if (files != null) {
                for (File child : files) {
                    processFiles(child, fileProcessor);
                }
            }
        } else {
            fileProcessor.accept(file);
        }
    }

    /**
     * Extracts the file extension from a filename.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 파일명에서 확장자를 추출합니다.
     *
     * @param fileName Filename | 파일명
     * @return File extension (lowercase, without dot) | 확장자 (소문자, 점 제외)
     */
    private static String getFileExtension(String fileName) {
        int lastDotIndex = fileName.lastIndexOf('.');
        return (lastDotIndex == -1) ? "" : fileName.substring(lastDotIndex + 1).toLowerCase();
    }

    // ========================================================================
    // Gradle Task 설정 헬퍼 메서드
    // ========================================================================

    /**
     * Applies build and Javadoc source settings (Internal Helper).
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 빌드 및 Javadoc 관련 소스 설정을 적용합니다.
     * <p>
     * {@code compileJava}, {@code Jar}, {@code Javadoc} 태스크에 대해 소스 제외 및 표준 옵션을 설정합니다.
     * </p>
     *
     * @param project       The Gradle project instance | Gradle 프로젝트 객체
     * @param excludedPaths List of source paths to exclude | 제외할 소스 경로 목록
     */
    private static void applySourceSettings(Project project, Set<String> excludedPaths) {
        // 1. 소스 제외 설정 (컴파일 및 JAR)
        if (excludedPaths != null && !excludedPaths.isEmpty()) {
            // 컴파일 태스크
            project.getTasks().named("compileJava", org.gradle.api.tasks.compile.JavaCompile.class).configure(task -> {
                task.exclude(fileDetails -> excludedPaths.contains(fileDetails.getRelativePath().toString()));
            });

            // JAR 태스크 (sourcesJar 포함)
            project.getTasks().withType(Jar.class).configureEach(task -> {
                task.exclude(fileDetails -> excludedPaths.contains(fileDetails.getRelativePath().toString()));
            });
        }

        // 2. Javadoc 설정 (표준 옵션 및 제외 경로)
        project.getTasks().withType(Javadoc.class).configureEach(javadoc -> {
            StandardJavadocDocletOptions options = (StandardJavadocDocletOptions) javadoc.getOptions();
            options.setEncoding("UTF-8");
            options.setDocEncoding("UTF-8");
            options.setCharSet("UTF-8");
            options.setJFlags(java.util.Arrays.asList("-Dfile.encoding=UTF-8"));
            options.addStringOption("encoding", "UTF-8");
            options.addStringOption("docencoding", "UTF-8");
            options.addStringOption("charset", "UTF-8");

            // 모든 경고 및 오류 검사 비활성화
            options.addStringOption("Xdoclint:none", "-quiet");

            // 공개 API 문서: public·protected 만 (private 멤버는 노출하지 않음) | Public API docs: public and protected only
            options.setMemberLevel(JavadocMemberLevel.PROTECTED);

            // 링크 및 상속 설정
            options.setLinkSource(true);
            options.setUse(true);

            // 타이틀 설정 (프로젝트 이름과 버전) | Title from the project name and version
            String docTitle = project.getName() + " " + project.getVersion() + " API";
            options.setWindowTitle(docTitle);
            options.setDocTitle(docTitle);

            // 커스텀 태그
            options.setTags(java.util.Arrays.asList("details:a:Details:", "example:a:Example:"));

            // 표준 태그
            options.setAuthor(true);
            options.setVersion(true);

            // HTML5 및 추가 옵션
            options.addBooleanOption("html5", true);
            options.addBooleanOption("notimestamp", true);

            // 오류 처리
            javadoc.setFailOnError(true);

            // Javadoc에서도 제외 경로 적용
            if (excludedPaths != null && !excludedPaths.isEmpty()) {
                javadoc.exclude(
                        fileDetails -> excludedPaths.contains(fileDetails.getRelativePath().toString()));
            }
        });
    }

    /**
     * Detects Shadow plugin and logs its status.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Shadow 플러그인 적용 여부를 감지하고 상태를 로깅합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @return {@code true} if Shadow plugin is applied | Shadow 플러그인 사용 여부
     */
    private static boolean notifyShadowPluginStatus(Project project) {
        boolean hasGradleupShadow = project.getPluginManager().hasPlugin("com.gradleup.shadow");
        boolean hasJohnrengelmanShadow = project.getPluginManager().hasPlugin("com.github.johnrengelman.shadow");
        boolean hasShadowPlugin = hasGradleupShadow || hasJohnrengelmanShadow;

        if (!hasShadowPlugin) {
            info(project, "ℹ️ [Shadow] Shadow 플러그인이 감지되지 않았습니다. 기본 JAR 패키징으로 진행합니다.",
                    "ℹ️ [Shadow] Shadow plugin not detected. Proceeding with standard JAR packaging.");
            info(project, "   Fat JAR(Shaded)가 필요하다면 'com.gradleup.shadow' 플러그인을 추가하세요.",
                    "   If you need Fat JAR (Shaded), please add 'com.gradleup.shadow' plugin.");
        } else {
            String detectedPlugin = hasGradleupShadow ? "com.gradleup.shadow" : "com.github.johnrengelman.shadow";
            info(project, "✅ [Shadow] Shadow 플러그인이 감지되었습니다 (" + detectedPlugin + ")",
                    "✅ [Shadow] Detected Shadow plugin (" + detectedPlugin + ")");
        }
        return hasShadowPlugin;
    }

    /**
     * Configures Shadow integration for Fat JAR and Publishing.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Shadow 통합 설정을 수행합니다 (Fat JAR 및 Publishing).
     *
     * @param project            The Gradle project instance | Gradle 프로젝트 객체
     * @param isBuildTask        Whether it's a build/assemble task | 빌드 태스크 여부
     * @param isAnyPublish       Whether it's a publishing task | 배포 태스크 여부
     * @param archiveBaseName    Archive base name | 아카이브 베이스 이름
     * @param version            Version string | 버전 문자열
     * @param combinedExtraFiles Files to include in the JAR | 포함할 추가 파일 세트
     */
    private static void configureShadowIntegration(Project project, boolean isBuildTask, boolean isAnyPublish,
            String archiveBaseName, String version, Set<String> combinedExtraFiles) {
        try {
            // 서브프로젝트 속성 로드 완료 후 라이선스 재수집 및 병합
            org.gradle.api.Task shadowTask = project.getTasks().findByName("shadowJar");
            if (shadowTask == null) {
                warn(project, "⚠️  [Shadow] shadowJar 태스크를 찾을 수 없습니다.", "⚠️  [Shadow] shadowJar task not found.");
                return;
            }

            Object shadowExtension = project.getExtensions().findByName("shadow");
            // shadowExtension은 null일 수도 있음 (Shadow 9.x 일부 버전 등)

            // Shadow JAR 상세 설정 분기
            if (isBuildTask && !isAnyPublish) {
                // [빌드 모드]: Fat JAR 생성 (Shaded + All Dependencies)
                configureShadowForBuild(project, shadowTask, shadowExtension, archiveBaseName, version,
                        combinedExtraFiles);
            } else if (isAnyPublish) {
                // [배포 모드]: Standard JAR 생성, 구현체만 Shaded (pom 의존성을 위해)
                configureShadowForPublish(project, shadowTask, shadowExtension, archiveBaseName, version,
                        combinedExtraFiles);
            }

            // 7. Shadow JAR 검증 태스크 등록 (사용자 설정 시) - 모든 모드 공통
            registerTestArtifactTask(project, shadowTask);

            // Shadow 플러그인의 startShadowScripts가 shadowJar를 사용하도록 자동 설정 보완
            if (shadowExtension != null && project.getPluginManager().hasPlugin("application")) {
                try {
                    java.lang.reflect.Method getApplicationMethod = shadowExtension.getClass()
                            .getMethod("getApplication");
                    Object applicationExtension = getApplicationMethod.invoke(shadowExtension);
                    if (applicationExtension != null) {
                        project.getLogger().debug("✅ [Shadow] application 확장 감지됨 - startShadowScripts -> shadowJar");
                    }
                } catch (NoSuchMethodException ignored) {
                    // ignore
                }
            }

            // 8. [Shadow] Outgoing Artifact 교체 (Project Dependency용)
            // 만약 이 프로젝트가 'shadedPackagePrefix'를 가지고 있다면,
            // 다른 프로젝트가 이 프로젝트를 의존성으로 참조할 때 Standard JAR 대신 Shadow JAR를 가져가도록 설정한다.
            if (shadedPackagePrefix(project) != null) {
                project.getLogger()
                        .lifecycle("🔧 [Shadow] Outgoing Artifact를 Shadow JAR로 교체합니다. (Project Dependencies용)");

                // Helper to replace artifacts
                org.gradle.api.Action<org.gradle.api.artifacts.Configuration> replaceArtifact = conf -> {
                    conf.getOutgoing().getArtifacts().clear();
                    conf.getOutgoing().artifact(shadowTask);
                };

                project.getConfigurations().named("apiElements").configure(replaceArtifact);
                project.getConfigurations().named("runtimeElements").configure(replaceArtifact);
            }

        } catch (Exception e) {
            project.getLogger().warn("⚠️  [Shadow] Shadow 플러그인 설정 중 오류: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * Configures packaging for Standard mode (Non-Shadow).
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Standard 모드 (Non-Shadow) 패키징 설정을 수행합니다.
     * <p>
     * 기본 {@code jar} 태스크를 설정하고, 설정에 따라 Fat JAR 기능을 선택적으로 활성화합니다.
     * </p>
     *
     * @param project            The Gradle project instance | Gradle 프로젝트 객체
     * @param isAnyPublish       Whether it's a publishing task | 배포 태스크 여부
     * @param version            Version string | 버전 문자열
     * @param combinedExtraFiles Files to include in the JAR | 포함할 추가 파일 세트
     */
    private static void configureStandardMode(Project project, boolean isAnyPublish, String version,
            Set<String> combinedExtraFiles) {
        // Fat JAR 생성 여부 결정 (배포 시에는 항상 Standard JAR)
        boolean buildFatJar;
        Object buildFatJarSetting = setting(project, "buildFatJar");
        if (buildFatJarSetting != null) {
            buildFatJar = isTrue(buildFatJarSetting);

            // [안전장치] 배포(publish) 중에는 사용자가 buildFatJar=true를 명시하더라도 강제로 무시한다.
            // Fat JAR를 그대로 배포하면 POM에는 implementation 의존성이 runtime scope로 남아있는 채로
            // 전이 의존성이 전파되는데, JAR 안에도 동일 클래스가 포함되어 있어 소비자 클래스패스에서
            // 클래스 중복/충돌이 발생할 수 있다.
            if (buildFatJar && isAnyPublish) {
                warn(
                        project,
                        "⚠️ [Packaging] 배포(publish) 중에는 'buildFatJar=true' 설정이 무시되고 Standard JAR로 강제 전환됩니다. " +
                                "Fat JAR를 배포하면 POM의 전이 의존성과 겹쳐 소비자 클래스패스에서 클래스 중복이 발생할 수 있습니다.",
                        "⚠️ [Packaging] 'buildFatJar=true' is ignored during publishing and forced to Standard JAR. " +
                                "Publishing a Fat JAR alongside POM transitive dependencies can cause duplicate classes on consumers' classpath.");
                buildFatJar = false;
            }
        } else {
            buildFatJar = !isAnyPublish;
        }

        if (buildFatJar) {
            project.getLogger().lifecycle("🚀 [Packaging] Mode: Fat JAR (Includes all dependencies)");
        } else {
            project.getLogger().lifecycle("🚀 [Packaging] Mode: Standard JAR (Dependencies excluded for publishing)");
        }

        final boolean finalBuildFatJar = buildFatJar;

        // Dependency license files, kept per dependency so none is dropped as a duplicate | 의존성 라이선스 파일을 의존성별로 보존 (중복으로 버려지지 않도록)
        final var dependencyNotices = finalBuildFatJar ? registerDependencyNoticesTask(project) : null;

        project.getTasks().named("jar", Jar.class).configure(task -> {
            // [Fix] Gradle 9.2.1+ Implicit Dependency Error 해결
            // runtimeClasspath의 의존성(프로젝트 포함)을 명시적으로 dependsOn에 추가하여 실행 순서를 보장합니다.
            // Fat JAR 여부와 관계없이 순서를 보장하는 것이 안전합니다.
            org.gradle.api.artifacts.Configuration runtimeConfig = project.getConfigurations()
                    .getByName("runtimeClasspath");
            task.dependsOn(runtimeConfig);

            if (finalBuildFatJar) {
                project.getLogger().lifecycle("📦 Building Fat JAR (including dependencies)");

                // Gradle의 증분 빌드를 위해 입력 파일(Inputs)로도 명시합니다.
                task.getInputs().files(runtimeConfig);

                task.from(
                        project.getConfigurations().getByName("runtimeClasspath")
                                .getIncoming()
                                .getArtifacts()
                                .getResolvedArtifacts()
                                .map(artifactResults -> {
                                    Set<String> excludes = getTransitiveDependenciesOfLocalProjects(project);
                                    List<Object> sources = new ArrayList<>();

                                    for (ResolvedArtifactResult artifact : artifactResults) {
                                        ComponentIdentifier id = artifact.getId().getComponentIdentifier();
                                        String idStr = null;

                                        if (id instanceof ModuleComponentIdentifier) {
                                            ModuleComponentIdentifier mid = (ModuleComponentIdentifier) id;
                                            idStr = mid.getGroup() + ":" + mid.getModule();
                                        } else if (id instanceof ProjectComponentIdentifier) {
                                            // 프로젝트 의존성의 경우, 로컬 프로젝트의 전이 의존성에서 제외되지 않으므로 포함
                                            // 필요한 경우 여기서 추가 로직 수행
                                        }

                                        if (idStr == null || !excludes.contains(idStr)) {
                                            File file = artifact.getFile();
                                            // License files of dependencies go to META-INF/licenses/<module>/ instead, so they neither
                                            // replace this project's own (licenses/NOTICE, README.md) nor each other (META-INF/LICENSE.txt)
                                            // | 의존성 라이선스 파일은 META-INF/licenses/<module>/ 로 옮겨, 이 프로젝트 파일이나 서로를 덮지 않게 함
                                            sources.add(file.isDirectory()
                                                    ? project.fileTree(file, tree -> tree.exclude(DEPENDENCY_NOTICE_PATTERNS))
                                                    : project.zipTree(file).matching(tree -> tree.exclude(DEPENDENCY_NOTICE_PATTERNS)));
                                        } else {
                                            project.getLogger()
                                                    .debug("   🚫 [FatJar] Skipping duplicated dependency: " + idStr);
                                        }
                                    }
                                    return sources;
                                }));
                task.into("META-INF/licenses", spec -> spec.from(dependencyNotices));
            } else {
                project.getLogger().lifecycle("📦 Building standard JAR (dependencies separate)");
            }

            // 추가 파일 포함
            includeExtraFiles(task, project, combinedExtraFiles);

            // 중복 파일 처리 전략
            task.setDuplicatesStrategy(DuplicatesStrategy.EXCLUDE);

            // Manifest 설정
            applyManifest(task, project, version);
            if (finalBuildFatJar) {
                // 합친 의존성에 Multi-Release JAR(예: jsch 의 META-INF/versions/15 EdDSA 구현)가 있으면 이 표시가 있어야
                // JVM 이 버전별 클래스를 쓴다. 없으면 기본 클래스만 쓰여 기능이 조용히 빠진다(jsch: ed25519 키 로그인 실패).
                // 버전별 폴더가 없는 JAR 에는 아무 영향이 없다.
                task.manifest(manifest -> manifest.attributes(Map.of("Multi-Release", "true")));
            }
        });
    }

    /**
     * License, notice and readme files of a dependency archive (root and META-INF) | 의존성 아카이브의 라이선스·고지·README 파일
     */
    static final String[] DEPENDENCY_NOTICE_PATTERNS = { "LICENSE*", "NOTICE*", "README*", "licenses/**",
            "META-INF/LICENSE*", "META-INF/NOTICE*" };

    /** Whether an archive entry is one of {@link #DEPENDENCY_NOTICE_PATTERNS} | 해당 패턴의 항목인지 */
    static boolean isDependencyNotice(String entryName) {
        var name = entryName.replace('\\', '/');
        if (name.endsWith("/")) {
            return false;
        }
        if (name.startsWith("licenses/")) {
            return true;
        }
        var slash = name.lastIndexOf('/');
        var dir = slash < 0 ? "" : name.substring(0, slash);
        var file = name.substring(slash + 1);
        if (dir.isEmpty()) {
            return file.startsWith("LICENSE") || file.startsWith("NOTICE") || file.startsWith("README");
        }
        return dir.equals("META-INF") && (file.startsWith("LICENSE") || file.startsWith("NOTICE"));
    }

    /**
     * Registers a task copying each bundled dependency's license files to {@code <module>/<original path>}; the Fat JAR
     * puts them under {@code META-INF/licenses/}.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Fat JAR 에 포함되는 의존성마다 라이선스 파일을 {@code <모듈>/<원래 경로>}로 복사하는 태스크를 등록합니다. Fat JAR 는 이를
     * {@code META-INF/licenses/} 아래에 넣습니다. 같은 경로({@code licenses/NOTICE}, {@code META-INF/LICENSE.txt})의 파일이 먼저 들어온
     * 쪽만 남고 조용히 버려지던 문제를 막습니다.
     */
    private static org.gradle.api.tasks.TaskProvider<org.gradle.api.Task> registerDependencyNoticesTask(Project project) {
        var runtimeConfig = project.getConfigurations().getByName("runtimeClasspath");
        var outputDir = project.getLayout().getBuildDirectory().dir("tmp/dependencyNotices");
        // Resolved lazily: name → archive for each bundled dependency | 지연 계산: 포함되는 의존성별 이름 → 아카이브
        var archives = runtimeConfig.getIncoming().getArtifacts().getResolvedArtifacts().map(results -> {
            Set<String> excludes = getTransitiveDependenciesOfLocalProjects(project);
            Map<String, File> byName = new java.util.LinkedHashMap<>();
            for (ResolvedArtifactResult artifact : results) {
                ComponentIdentifier id = artifact.getId().getComponentIdentifier();
                String name;
                if (id instanceof ModuleComponentIdentifier mid) {
                    if (excludes.contains(mid.getGroup() + ":" + mid.getModule())) {
                        continue;
                    }
                    name = byName.containsKey(mid.getModule()) ? mid.getGroup() + "." + mid.getModule() : mid.getModule();
                } else if (id instanceof ProjectComponentIdentifier pid) {
                    name = pid.getProjectName();
                } else {
                    name = artifact.getFile().getName();
                }
                byName.put(name, artifact.getFile());
            }
            return byName;
        });
        return project.getTasks().register("collectDependencyNotices", task -> {
            task.setDescription("Copies license files of bundled dependencies for the Fat JAR.");
            task.getInputs().files(runtimeConfig);
            task.getOutputs().dir(outputDir);
            task.doLast(t -> {
                var out = outputDir.get().getAsFile().toPath();
                try {
                    if (Files.exists(out)) {
                        try (var paths = Files.walk(out)) {
                            paths.sorted(java.util.Comparator.reverseOrder()).map(java.nio.file.Path::toFile)
                                    .forEach(File::delete);
                        }
                    }
                    Files.createDirectories(out);
                    for (var entry : archives.get().entrySet()) {
                        copyDependencyNotices(entry.getValue(), out.resolve(entry.getKey()));
                    }
                } catch (IOException e) {
                    throw new org.gradle.api.GradleException("Failed to collect dependency license files", e);
                }
            });
        });
    }

    /** Copies notice entries of a jar or classes directory into {@code target}, keeping their paths | 경로를 유지하여 복사 */
    static void copyDependencyNotices(File archive, java.nio.file.Path target) throws IOException {
        if (archive.isDirectory()) {
            var root = archive.toPath();
            try (var paths = Files.walk(root)) {
                for (var path : (Iterable<java.nio.file.Path>) paths::iterator) {
                    var relative = root.relativize(path).toString().replace(File.separatorChar, '/');
                    if (Files.isRegularFile(path) && isDependencyNotice(relative)) {
                        var destination = target.resolve(relative);
                        Files.createDirectories(destination.getParent());
                        Files.copy(path, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            return;
        }
        if (!archive.isFile()) {
            return;
        }
        try (var zip = new java.util.zip.ZipFile(archive)) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (entry.isDirectory() || !isDependencyNotice(entry.getName())) {
                    continue;
                }
                var destination = target.resolve(entry.getName()).normalize();
                if (!destination.startsWith(target)) {
                    continue; // Zip Slip guard | 경로 이탈 방지
                }
                Files.createDirectories(destination.getParent());
                try (var in = zip.getInputStream(entry)) {
                    Files.copy(in, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /**
     * Configures distribution packages (ZIP).
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 배포 패키지(ZIP) 생성을 위한 {@code distributions} 블록을 설정합니다.
     *
     * 목적:
     * 1. **종합적인 라이선스 준수:** JAR 파일 외부에 README.md (고지)와 licenses 폴더 (전문)를 포함하여 배포
     * (모든 라이선스 정책 이행)
     * 2. **라이브러리 배포:** 최종 JAR 파일과 모든 런타임 의존성 JAR을 하나의 ZIP 파일로 묶어 제공
     * 3. **배포 방법:** 'Gradle > Tasks > distribution > distZip' 실행
     * 4. **배포 형태:** 'build/distributions/S2Util-version.zip' 파일이 생성
     *
     *
     * 1. 사용자가 ZIP 파일을 압축 해제합 (예: S2Util-version/ 폴더 생성)
     * 2. 압축 해제된 폴더 내의 'lib' 폴더에 있는 모든 JAR 파일 (s2-util-version.jar 포함)을
     * 사용자 프로젝트의 클래스패스(Classpath)에 추가하여 사용
     * 3. 사용자는 라이선스 준수를 위해 ZIP 파일 루트의 'README.md'와 'licenses' 폴더를 보관해야 함
     * (애플리케이션의 docs 또는 third-party-licenses 폴더)
     *
     * @param project    The Gradle project instance | Gradle 프로젝트 객체
     * @param extraFiles List of extra files to include | 포함할 추가 파일 경로 목록 (예: 라이선스 파일 등)
     */
    private static void configureDistributions(Project project, Set<String> extraFiles) {
        org.gradle.api.distribution.DistributionContainer distributions = (org.gradle.api.distribution.DistributionContainer) project
                .getExtensions().findByName("distributions");
        if (distributions != null) {
            distributions.getByName("main").contents(contents -> {
                // 1. 추가 파일 (라이선스 등)
                if (extraFiles != null && !extraFiles.isEmpty()) {
                    contents.from(project.getRootDir(), copySpec -> {
                        copySpec.include(extraFiles);
                    });
                }

                // 2. 최종 JAR (lib 폴더)
                contents.from(project.getTasks().named("jar"), copySpec -> {
                    copySpec.into("lib");
                });

                // 3. 런타임 의존성 (lib 폴더)
                contents.from(project.getConfigurations().getByName("runtimeClasspath"), copySpec -> {
                    copySpec.into("lib");
                });

                contents.setDuplicatesStrategy(org.gradle.api.file.DuplicatesStrategy.EXCLUDE);
            });

            // distZip 중복 전략 설정
            project.getTasks().named("distZip", org.gradle.api.tasks.bundling.Zip.class).configure(task -> {
                task.setDuplicatesStrategy(org.gradle.api.file.DuplicatesStrategy.EXCLUDE);
            });
        }
    }

    /**
     * Corrects Gradle metadata generation and task dependencies.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Gradle 메타데이터 생성 및 태스크 의존성 순서를 교정합니다.
     * <p>
     * {@code maven-publish} 플러그인 실행 시, 배포용 아티팩트가 메타데이터보다 먼저 생성되도록 강제하여 배포 오류를 방지합니다.
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    private static void fixMetadataGeneration(Project project) {
        // Maven 배포를 위한 메타데이터 생성 태스크를 찾아 의존성을 명시적으로 설정
        // standardJar는 실제 배포 아티팩트가 아니라 순서 보장 전용 태스크임 (registerStandardJarTask 참고)
        try {
            project.getTasks().named("generateMetadataFileForMavenJavaPublication").configure(task -> {
                // standardJar 태스크가 존재한다면 그 결과를 보고 메타데이터를 만들도록 강제
                task.dependsOn(project.getTasks().named("standardJar"));
            });
        } catch (Exception ignored) {
            // 태스크가 없는 프로젝트(배포 설정이 없는 경우 등)에서는 조용히 무시하여 범용성 유지
        }
    }

    // ========================================================================
    // JAR 및 배포 설정 메서드
    // ========================================================================

    /**
     * Determines whether to generate a Source JAR.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Source JAR 생성 여부를 결정합니다.
     *
     * 소스 JAR 생성 조건:
     * 1. 원격 배포 시 GitHub API로 비공개 여부 확인
     * 2. 비공개 리포지토리: 항상 생성
     * 3. 공개 리포지토리: 안전한 태스크(local build/test)에서만 생성
     * - 안전한 태스크: 로컬 빌드/테스트용 (assemble, build, jar, sourcesJar, publishToMavenLocal)
     * - 공개 리포지토리에 publish 실행 시 소스 코드 노출 방지
     * <p>
     * <b>결정 로직:</b>
     * <ol>
     * <li><b>Maven Central (OSSRH):</b> 무조건 생성 (true)</li>
     * <li><b>User Override:</b> {@code project.ext.enableSourceJar}가 이미 true이면 (true)</li>
     * <li><b>Remote Publish:</b> GitHub Packages인 경우 Private 리포지토리면 (true), Public이면 (false)</li>
     * <li><b>Local Build:</b> 안전한 태스크(assemble, build, 등) 실행 시 (true)</li>
     * </ol>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @return {@code true} if Source JAR should be generated | Source JAR 생성 여부
     */
    public static boolean determineSourceJarStatus(Project project) {
        Project rootProject = project.getRootProject();

        // 1. Maven Central (OSSRH) 배포 감지 - 최우선 순위
        // (Task 이름에 'OSSRH' 또는 'Central'이 포함되는지 확인)
        List<String> taskNames = project.getGradle().getStartParameter().getTaskNames();
        boolean isCentralPublish = taskNames.stream()
                .anyMatch(name -> name.toUpperCase().contains("OSSRH") || name.toUpperCase().contains("CENTRAL"));

        if (isCentralPublish) {
            info(project, "🌍 [설정] Maven Central 배포가 감지되었습니다. 소스 JAR 생성을 강제 활성화합니다.",
                    "🌍 [Config] Maven Central publish detected. Forcing Source JAR generation.");
            rootProject.getExtensions().getExtraProperties().set("enableSourceJar", true);
            return true;
        }

        // 2. 기존 설정 확인 (이미 true로 설정되어 있으면 유지)
        if (rootProject.getExtensions().getExtraProperties().has("enableSourceJar")) {
            Object existingVal = rootProject.getExtensions().getExtraProperties().get("enableSourceJar");
            if (Boolean.TRUE.equals(existingVal) || "true".equalsIgnoreCase(String.valueOf(existingVal))) {
                // 이미 활성화된 상태라면 유지
                return true;
            }
        }

        // 3. Remote Publish 여부 확인
        boolean isAnyPublish = taskNames.stream().anyMatch(name -> name.toLowerCase().contains("publish"));
        boolean isLocalPublish = taskNames.stream().anyMatch(name -> name.toLowerCase().contains("mavenlocal"));
        boolean isRemotePublish = isAnyPublish && !isLocalPublish;

        boolean enableSourceJar = false;
        String reason = "";

        if (isRemotePublish) {
            // GitHub Packages 등의 원격 배포
            // 문자열이 아닌 값(-P 가 아닌 ext 로 넣은 URI 등)도 읽도록 캐스팅하지 않고 문자열로 바꾼다
            String repoBaseUrl = java.util.Objects.toString(rootProject.findProperty("REPO_BASE_URL"), null);
            String githubToken = java.util.Objects.toString(rootProject.findProperty("GITHUB_TOKEN"), null);

            if (repoBaseUrl != null && githubToken != null) {
                boolean isPrivate = GitHubPackagesClient.isRepoPrivate(repoBaseUrl, githubToken);
                if (isPrivate) {
                    enableSourceJar = true;
                    reason = "비공개 리포지토리 (Private Repository)";
                } else {
                    enableSourceJar = false;
                    reason = "공개 리포지토리 (Public Repository) - 소스 비공개";
                }
            } else {
                // 정보가 없으면 기본적으로 생성 안 함 (안전하게)
                enableSourceJar = false;
                reason = "리포지토리 정보 부족";
            }
        } else {
            // 4. 로컬 빌드/테스트
            // 사용자의 요청으로 로컬 빌드 시에는 무조건 소스 JAR 생성 활성화
            enableSourceJar = true;
            reason = "로컬 빌드 시 항상 생성 (User Request)";
        }

        // 결과 저장 및 로깅
        rootProject.getExtensions().getExtraProperties().set("enableSourceJar", enableSourceJar);

        if (enableSourceJar) {
            info(project, "📦 [설정] 소스 JAR 생성 활성화: " + reason, "📦 [Config] Source JAR generation enabled: " + reason);
        } else {
            info(project, "🚫 [설정] 소스 JAR 생성 비활성화: " + reason, "🚫 [Config] Source JAR generation disabled: " + reason);
        }

        return enableSourceJar;
    }

    /**
     * Registers a Standard JAR task for publishing.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 배포 전용 Standard JAR 태스크를 등록합니다.
     * <p>
     * ⚠️ 주의: 이 태스크가 생성하는 {@code build/libs/*-standard.jar} 산출물은 실제 Maven Publication의
     * 아티팩트로 사용되지 않는다. {@link #fixMetadataGeneration(Project)}에서 Gradle 9.2.1+의
     * 암묵적 태스크 의존성 오류(Implicit Dependency Error)를 피하기 위해 순서 보장용으로만 참조된다.
     * 실제 배포되는 아티팩트는 Standard 모드에서는 {@code jar}, Shadow 모드에서는 {@code shadowJar}이다.
     * 향후 이 태스크를 제거하거나 용도를 변경하려면 반드시 {@code fixMetadataGeneration}과의 연결부터 확인할 것.
     * </p>
     *
     * @param project         The Gradle project instance | Gradle 프로젝트 객체
     * @param archiveBaseName Archive base name | JAR 파일 기본 이름
     * @param version         Project version | 프로젝트 버전
     * @param licensePaths    List of license file paths | 포함할 라이선스 파일 경로 목록
     */
    public static void registerStandardJarTask(Project project, String archiveBaseName, String version,
            Set<String> licensePaths) {
        project.getTasks().register("standardJar", Jar.class, task -> {
            task.getArchiveBaseName().set(archiveBaseName);
            task.getArchiveClassifier().set("standard"); // 기본 jar와 충돌 방지를 위해 standard 사용

            // main 소스셋의 출력을 포함
            SourceSetContainer sourceSets = project.getExtensions().getByType(SourceSetContainer.class);
            task.from(sourceSets.getByName("main").getOutput());

            // 라이선스 파일 포함
            if (licensePaths != null && !licensePaths.isEmpty()) {
                task.from(project.getRootDir(), spec -> {
                    spec.include(licensePaths);
                });
            }

            // Manifest 설정
            task.manifest(manifest -> {
                Map<String, String> attributes = new HashMap<>();
                attributes.put("Implementation-Title", project.getName());
                attributes.put("Implementation-Version", String.valueOf(version));
                attributes.put("Built-JDK", System.getProperty("java.version"));
                manifest.attributes(attributes);
            });
        });
    }

    // ========================================================================

    /**
     * Centrally enforces UTF-8 encoding for Java compilation, testing, and execution environments.
     * <p>
     * This setting fundamentally resolves Korean character corruption issues common on
     * Windows platforms by automatically injecting {@code -Dfile.encoding=UTF-8} into all
     * JVM-based tasks.
     * </p>
     *
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 프로젝트의 Java 컴파일, 테스트, 실행 환경에 UTF-8 인코딩을 중앙에서 강제합니다.
     * <p>
     * 이 설정은 Windows 환경에서 발생하는 한글 깨짐 문제를 근본적으로 해결하며, 모든 JVM 기반 태스크에
     * {@code -Dfile.encoding=UTF-8} 옵션을 자동으로 주입합니다.
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void enforceUtf8Encoding(Project project) {
        /*
         * 컴파일 태스크: 소스 인코딩 및 컴파일러 JVM 인코딩 강제
         * - JavaCompile 태스크는 .java 파일을 컴파일하며, ForkOptions를 통해 javac 프로세스의 JVM 인코딩을 설정한다.
         */
        project.getTasks().withType(org.gradle.api.tasks.compile.JavaCompile.class).configureEach(task -> {
            // 소스 파일의 인코딩을 UTF-8로 설정한다.
            task.getOptions().setEncoding("UTF-8");

            // 컴파일러(javac)가 실행되는 JVM에 인코딩 인자를 전달하여 콘솔 깨짐을 방지한다.
            // 사용자가 먼저 지정한 fork JVM 인자(-Xmx 등)를 지우지 않도록 없을 때만 더한다
            List<String> forkJvmArgs = new ArrayList<>(
                    Optional.ofNullable(task.getOptions().getForkOptions().getJvmArgs()).orElse(List.of()));
            if (!forkJvmArgs.contains("-Dfile.encoding=UTF-8")) {
                forkJvmArgs.add("-Dfile.encoding=UTF-8");
            }
            task.getOptions().getForkOptions().setJvmArgs(forkJvmArgs);
        });

        /*
         * 테스트 태스크: 테스트 런타임 인코딩 강제
         * - getJvmArgs()는 사본을 돌려주므로 add()는 반영되지 않는다. defaultCharacterEncoding 으로 -Dfile.encoding 을 지정한다.
         * | getJvmArgs() returns a copy, so add() is lost; defaultCharacterEncoding sets -Dfile.encoding
         */
        project.getTasks().withType(org.gradle.api.tasks.testing.Test.class)
                .configureEach(testTask -> testTask.setDefaultCharacterEncoding("UTF-8"));

        /*
         * 애플리케이션 실행 태스크: 런타임 인코딩 강제 (application 플러그인이 나중에 적용되어도 반영)
         * | Application run tasks, also when the application plugin is applied later
         */
        project.getPluginManager().withPlugin("application", plugin -> project.getTasks()
                .withType(org.gradle.api.tasks.JavaExec.class)
                .configureEach(runTask -> runTask.setDefaultCharacterEncoding("UTF-8")));

        /*
         * Javadoc 태스크: Javadoc 생성 인코딩 설정 (선택적)
         * - Javadoc 생성 시 문서 내 한글 깨짐을 방지한다.
         */
        project.getTasks().withType(org.gradle.api.tasks.javadoc.Javadoc.class).configureEach(javadocTask -> {
            javadocTask.getOptions().setEncoding("UTF-8");
        });
    }

    // ========================================================================
    // 범용 Java 컨벤션 (General-Purpose Java Conventions)
    // 배포 여부와 무관하게 어떤 Gradle Java 프로젝트에도 안전하게 적용 가능한 설정들.
    // General-purpose settings safe for any Gradle Java project, regardless of publishing.
    // ========================================================================

    /**
     * Adds compiler arguments that are safe defaults for any Java project, currently just
     * {@code -parameters} so parameter names remain available for reflection-based frameworks
     * (Spring, Jackson, etc.).
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 어떤 Java 프로젝트에도 안전하게 적용 가능한 컴파일러 옵션을 추가합니다.
     * 현재는 Spring/Jackson 등 리플렉션 기반 프레임워크가 파라미터명을 인식할 수 있도록
     * {@code -parameters} 하나만 추가합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void configureCommonCompilerArgs(Project project) {
        project.getTasks().withType(org.gradle.api.tasks.compile.JavaCompile.class).configureEach(task -> {
            if (!task.getOptions().getCompilerArgs().contains("-parameters")) {
                task.getOptions().getCompilerArgs().add("-parameters");
            }
        });
    }

    /**
     * Configures the {@code compileOnlyInternal} configuration for internal compile-time dependencies.
     * <p>
     * Dependencies added to {@code compileOnlyInternal} are available during compilation
     * (and test compilation) but are excluded from consumer runtime documentation (README/MANUAL).
     * </p>
     *
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 내부 컴파일 전용 의존성을 위한 {@code compileOnlyInternal} 설정을 구성합니다.
     * <p>
     * {@code compileOnlyInternal}에 추가된 의존성은 메인 및 테스트 컴파일 클래스패스에 포함되지만,
     * 엔드유저용 런타임 필수 의존성 문서(README/MANUAL) 수집 대상에서는 제외됩니다.
     * </p>
     *
     * <p>
     * <b>Example Usage:</b>
     * </p>
     *
     * <pre>{@code
     * dependencies {
     *     "compileOnlyInternal"(libs.errorprone.annotations)
     * }
     * }</pre>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void configureCompileOnlyInternal(Project project) {
        org.gradle.api.artifacts.ConfigurationContainer configs = project.getConfigurations();
        org.gradle.api.artifacts.Configuration compileOnlyInternal = configs.maybeCreate("compileOnlyInternal");
        compileOnlyInternal.setCanBeConsumed(false);
        compileOnlyInternal.setCanBeResolved(false);
        compileOnlyInternal.setDescription("Compile-time dependencies not exposed to consumers or manual documentation");

        configs.matching(c -> "compileClasspath".equals(c.getName()) || "testCompileClasspath".equals(c.getName()))
                .all(c -> c.extendsFrom(compileOnlyInternal));
    }

    /**
     * Applies common JUnit 5 test defaults: the JUnit Platform test engine and extra console/IO
     * encoding hardening on top of {@link #enforceUtf8Encoding(Project)}.
     * <p>
     * This is opt-in rather than applied automatically by the plugin: forcing the JUnit Platform
     * on a project that still relies on plain JUnit 4 (without the vintage engine) would silently
     * skip its tests, so only call this for projects that actually run JUnit 5 (Jupiter) tests.
     * </p>
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * JUnit 5(Jupiter) 공통 테스트 기본값(JUnit Platform 사용 + {@link #enforceUtf8Encoding(Project)}에
     * 더한 추가적인 콘솔/IO 인코딩 강화)을 적용합니다.
     * <p>
     * 플러그인에 의해 자동 적용되지 않고 명시적으로 호출해야 합니다. JUnit 4를 그대로 쓰는 프로젝트에
     * (vintage 엔진 없이) 강제로 적용하면 테스트가 조용히 스킵되므로, 실제로 JUnit 5를 사용하는
     * 프로젝트에서만 호출해야 합니다.
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void configureTestDefaults(Project project) {
        project.getTasks().withType(org.gradle.api.tasks.testing.Test.class).configureEach(task -> {
            task.useJUnitPlatform();
            // jvmArgs(...) appends; getJvmArgs() is a copy without them, so check getAllJvmArgs() | jvmArgs(...)로 추가하고 getAllJvmArgs()로 중복 확인
            if (!task.getAllJvmArgs().contains("-Dsun.jnu.encoding=UTF-8")) {
                task.jvmArgs("-Dsun.jnu.encoding=UTF-8");
            }
        });
    }

    /**
     * Configures the Java toolchain and source/target compatibility from the {@code javaVersion}
     * (and optional {@code releaseCompatibility}) extra properties, looked up on the project itself
     * first and then on the root project.
     * <p>
     * {@code javaVersion} selects the JDK used to compile (the toolchain). {@code releaseCompatibility},
     * when set to a different value, lets the project compile with a newer JDK while still producing
     * bytecode compatible with an older Java release; when unset it defaults to {@code javaVersion},
     * so plain single-version projects need not set it at all.
     * </p>
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@code javaVersion}(및 선택적인 {@code releaseCompatibility}) extra 프로퍼티를 기반으로
     * Java 툴체인과 source/target 호환성을 설정합니다. 두 프로퍼티 모두 프로젝트 자신 → 루트 프로젝트
     * 순으로 조회합니다.
     * <p>
     * {@code javaVersion}은 컴파일에 사용할 JDK(툴체인)를 지정합니다. {@code releaseCompatibility}를
     * {@code javaVersion}과 다르게 설정하면, 최신 JDK로 컴파일하면서도 이전 Java 버전과 호환되는
     * 바이트코드를 생성할 수 있습니다. {@code --release}로 컴파일하므로 이전 버전에 없는 JDK API 를 쓰면 컴파일 오류가 납니다. 설정하지 않으면 {@code javaVersion}과 동일하게 처리되므로,
     * 단일 버전만 쓰는 일반 프로젝트는 아예 설정할 필요가 없습니다.
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void configureJavaCompatibility(Project project) {
        if (!project.getPluginManager().hasPlugin("java")) {
            warn(project, "⚠️ [Java 호환성] 'java' 플러그인이 없어 툴체인/호환성 설정을 건너뜁니다.",
                    "⚠️ [Java Compatibility] 'java' plugin not found. Skipping toolchain/compatibility setup.");
            return;
        }

        JavaVersion toolchainVersion = findProperty(project, "javaVersion", JavaVersion.class, JavaVersion.current());
        JavaVersion releaseVersion = findProperty(project, "releaseCompatibility", JavaVersion.class, toolchainVersion);

        project.getExtensions().configure(org.gradle.api.plugins.JavaPluginExtension.class, java -> {
            java.toolchain(toolchain -> toolchain.getLanguageVersion()
                    .set(org.gradle.jvm.toolchain.JavaLanguageVersion.of(toolchainVersion.getMajorVersion())));
            java.setSourceCompatibility(releaseVersion);
            java.setTargetCompatibility(releaseVersion);
        });

        // --release also checks the JDK API: with only -source/-target, a newer-JDK call such as List.getFirst() compiles
        // and fails on the older runtime | --release 는 JDK API 까지 검사한다. -source/-target 만 쓰면 새 JDK 전용 호출(List.getFirst()
        // 등)이 컴파일되어 이전 버전 런타임에서야 실패함
        int release = Integer.parseInt(releaseVersion.getMajorVersion());
        project.getTasks().withType(org.gradle.api.tasks.compile.JavaCompile.class)
                .configureEach(task -> task.getOptions().getRelease().set(release));
    }

    /**
     * Looks up an extra property (i.e. {@code extra["..."]}/{@code ext.set(...)}) on the project
     * itself, falling back to the root project, and returns {@code fallback} if neither has it
     * (or the value is not an instance of {@code type}).
     * <p>
     * Deliberately reads {@link org.gradle.api.plugins.ExtraPropertiesExtension} directly instead
     * of {@code Project.hasProperty}/{@code property}: those also walk up to parent projects
     * implicitly, which Gradle has deprecated (removed in Gradle 10) and would otherwise emit a
     * warning here even though this method already does its own explicit root-project fallback.
     * </p>
     *
     * @param project  The Gradle project instance | Gradle 프로젝트 객체
     * @param key      Extra property name | extra 프로퍼티 이름
     * @param type     Expected value type | 기대하는 값 타입
     * @param fallback Value to use when not found | 값을 찾지 못했을 때 사용할 기본값
     * @return Resolved property value, or {@code fallback} | 조회된 프로퍼티 값, 없으면 {@code fallback}
     */
    private static <T> T findProperty(Project project, String key, Class<T> type, T fallback) {
        org.gradle.api.plugins.ExtraPropertiesExtension ownExtra = project.getExtensions().getExtraProperties();
        org.gradle.api.plugins.ExtraPropertiesExtension rootExtra = project.getRootProject().getExtensions()
                .getExtraProperties();
        Object value = ownExtra.has(key) ? ownExtra.get(key) : (rootExtra.has(key) ? rootExtra.get(key) : null);
        return type.isInstance(value) ? type.cast(value) : fallback;
    }

    /**
     * Registers the {@code copyDependencies} task.
     * <p>
     * This task copies all runtime dependencies into a specific directory,
     * which is useful for manual distribution or artifact analysis.
     * </p>
     *
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 의존성 복사 태스크({@code copyDependencies})를 등록합니다.
     * <p>
     * 모든 런타임 의존성을 특정 디렉토리로 복사하여 수동 배포나 아티팩트 분석에 활용할 수 있게 합니다.
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void registerCopyDependenciesTask(Project project) {
        project.getTasks().register("copyDependencies", Copy.class, task -> {
            // Lazy configuration via provider
            task.from(project.getProviders().provider(() -> {
                List<File> filesToCopy = new ArrayList<>();
                org.gradle.api.artifacts.Configuration runtimeConfig = project.getConfigurations()
                        .findByName("runtimeClasspath");

                if (runtimeConfig != null && runtimeConfig.isCanBeResolved()) {
                    // Use resolved configuration to access artifacts and their metadata
                    for (ResolvedArtifact artifact : runtimeConfig.getResolvedConfiguration().getResolvedArtifacts()) {
                        ComponentIdentifier id = artifact.getId().getComponentIdentifier();

                        // 1. 로컬 프로젝트 제외 (s2-core 등)
                        if (id instanceof ProjectComponentIdentifier) {
                            continue;
                        }

                        // 2. Gradle 시스템 라이브러리 및 빌드 도구 제외
                        // (Gradle Plugin 프로젝트 특성상 runtimeClasspath에 Gradle API가 포함될 수 있음)
                        String group = artifact.getModuleVersion().getId().getGroup();
                        if (group != null) {
                            if (group.startsWith("org.gradle") ||
                                    group.startsWith("org.codehaus.groovy") || // Gradle bundled Groovy
                                    group.startsWith("org.jetbrains.kotlin") || // Gradle bundled Kotlin
                                    group.startsWith("ant")) { // Often bundled with Gradle
                                continue;
                            }
                        }

                        filesToCopy.add(artifact.getFile());
                    }
                }
                return filesToCopy;
            }));

            // 멀티 프로젝트에서도 루트의 dependencies 폴더로 모으기 위해 rootProject 기준 경로 사용
            task.into(project.getRootProject().getLayout().getProjectDirectory().dir("dependencies"));

            // 중복 파일 허용 (여러 모듈이 동일 라이브러리 의존 시)
            task.setDuplicatesStrategy(DuplicatesStrategy.INCLUDE);
        });
    }

    /**
     * Verifies the consistency of the Gradle build environment.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Gradle 빌드 환경의 일관성(Consistency)을 검증합니다.
     * <p>
     * 현재 실행 중인 Gradle 버전과 {@code gradle-wrapper.properties}에 설정된 목표 버전을 비교하여,
     * 일치하지 않을 경우 경고 메시지와 해결 방법을 안내합니다.
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void checkGradleConsistency(Project project) {
        // 1. 실제 실행 버전 (Runtime Version) 가져오기
        String actualRuntimeVersion = project.getGradle().getGradleVersion();

        // 2. Wrapper 설정 파일에서 목표 버전 가져오기 (Configured Version)
        String configuredTargetVersion = getWrapperConfiguredVersion(project);

        // 3. 버전 비교 및 경고 출력
        if (configuredTargetVersion != null && !actualRuntimeVersion.equals(configuredTargetVersion)) {

            String separator = "==================================================================================";

            if (isKorean()) {
                project.getLogger().warn(separator);
                project.getLogger().warn("⚠️ [S2BuildSupport] Gradle Wrapper 버전 편차 감지됨!");
                project.getLogger().warn("");
                project.getLogger().warn("  - 현재 실행 버전 (Runtime):   " + actualRuntimeVersion);
                project.getLogger().warn("  - 프로젝트 목표 버전 (Wrapper): " + configuredTargetVersion);
                project.getLogger().warn("");
                project.getLogger().warn("  ➡️ 현재 상황에 맞춰 다음 중 하나의 조치를 취해 주세요:");
                project.getLogger().warn("");
                project.getLogger().warn("  [A] 프로젝트 표준(목표 버전: " + configuredTargetVersion + ")으로 빌드하려면:");
                project.getLogger().warn("     시스템에 설치된 'gradle' 대신, './gradlew build'를 사용해 주세요.([프로젝트 루트]/gradlew)");
                project.getLogger().warn("");
                project.getLogger().warn("  [B] 현재 실행 버전(" + actualRuntimeVersion
                        + ")으로 Wrapper 설정을 업데이트하려면 (⚠️ 신중히 결정, 시스템에 설치된 `Gradle`을 사용):");
                project.getLogger().warn("     gradle wrapper --gradle-version " + actualRuntimeVersion);
                project.getLogger().warn(separator);
            } else {
                project.getLogger().warn(separator);
                project.getLogger().warn("⚠️ [S2BuildSupport] Gradle Wrapper version divergence detected!");
                project.getLogger().warn("");
                project.getLogger().warn("  - Current Runtime Version:   " + actualRuntimeVersion);
                project.getLogger().warn("  - Project Target Version (Wrapper): " + configuredTargetVersion);
                project.getLogger().warn("");
                project.getLogger().warn("  ➡️ Please take one of the following actions based on your situation:");
                project.getLogger().warn("");
                project.getLogger().warn(
                        "  [A] To build with project standard (Target Version: " + configuredTargetVersion + "):");
                project.getLogger().warn(
                        "     Please use './gradlew build' instead of system-installed 'gradle'. ([Project Root]/gradlew)");
                project.getLogger().warn("");
                project.getLogger().warn("  [B] To update Wrapper settings to current runtime version ("
                        + actualRuntimeVersion + ") (⚠️ Be cautious, uses your installed `Gradle`):");
                project.getLogger().warn("     gradle wrapper --gradle-version " + actualRuntimeVersion);
                project.getLogger().warn(separator);
            }
        }
    }

    /**
     * 프로젝트의 'gradle-wrapper.properties' 파일을 읽어 'distributionUrl' 속성에서 설정된 Gradle 버전을 추출한다.
     *
     * @param project 현재 Gradle Project 객체
     * @return Wrapper에 설정된 Gradle 버전 문자열 (예: "9.2.1"). 파일이 없거나 파싱에 실패하면 null을 반환
     */
    private static String getWrapperConfiguredVersion(Project project) {
        // gradle/wrapper/gradle-wrapper.properties 파일 경로
        File wrapperPropertiesFile = project.getRootProject().file("gradle/wrapper/gradle-wrapper.properties");

        if (!wrapperPropertiesFile.exists()) {
            project.getLogger()
                    .warn("[S2BuildSupport] 경고: gradle-wrapper.properties 파일이 존재하지 않습니다. Wrapper 설정을 확인해 주세요.");
            return null;
        }

        Properties properties = new Properties();
        try (FileInputStream input = new FileInputStream(wrapperPropertiesFile)) {
            properties.load(input);
            String distributionUrl = properties.getProperty("distributionUrl");

            if (distributionUrl != null) {
                // distributionUrl에서 버전 문자열을 추출하는 정규식
                // "gradle-" 와 "-bin.zip"/"-all.zip" 사이의 전체 토큰을 캡처하여
                // 2단계(예: 9.0), 3단계(예: 9.2.1) 버전은 물론 milestone/rc 형태(예: 9.0-milestone-1)까지 지원한다.
                // 예: https\://.../gradle-9.2.1-bin.zip -> 9.2.1 추출
                // 예: https\://.../gradle-9.0-milestone-1-all.zip -> 9.0-milestone-1 추출
                Pattern pattern = Pattern.compile("gradle-([0-9][\\w.\\-]*)-(?:bin|all)\\.zip");
                Matcher matcher = pattern.matcher(distributionUrl);

                if (matcher.find()) {
                    return matcher.group(1); // 첫 번째 캡처 그룹(버전) 반환
                }
            }
        } catch (IOException e) {
            project.getLogger().error("[S2BuildSupport] Wrapper 설정 파일을 읽는 중 오류 발생: " + e.getMessage());
        }
        return null;
    }

    // ========================================================================
    // Private 헬퍼 메서드 (Helper Methods)
    // ========================================================================

    /**
     * 프로젝트의 아카이브 기본 이름을 추출한다.
     * <p>
     * base.archivesName 속성이 있으면 사용하고, 없으면 프로젝트 이름을 반환한다.
     * </p>
     *
     * @param project Gradle 프로젝트 객체
     * @return 아카이브 기본 이름
     */
    private static String getArchiveBaseName(Project project) {
        try {
            // base.archivesName 속성 사용 (동적 접미사 반영)
            return project.getExtensions().getByType(org.gradle.api.plugins.BasePluginExtension.class)
                    .getArchivesName().get();
        } catch (Exception e) {
            // 없으면 프로젝트 이름 사용
            return project.getName();
        }
    }

    /**
     * JAR 태스크에 표준 Manifest 정보를 설정한다.
     *
     * @param jarTask JAR 태스크
     * @param project Gradle 프로젝트 객체
     * @param version 버전 문자열
     */
    private static void applyManifest(Jar jarTask, Project project, String version) {
        jarTask.manifest(manifest -> {
            Map<String, String> attributes = new HashMap<>();
            attributes.put("Implementation-Title", project.getName());
            attributes.put("Implementation-Version", version);
            attributes.put("Built-JDK", System.getProperty("java.version"));
            manifest.attributes(attributes);
        });
    }

    /**
     * JAR 태스크에 추가 파일(라이선스 등)을 포함한다.
     *
     * @param jarTask    JAR 태스크
     * @param project    Gradle 프로젝트 객체
     * @param extraFiles 포함할 파일 경로 목록
     */
    public static void includeExtraFiles(Jar jarTask, Project project, Set<String> extraFiles) {
        if (extraFiles != null && !extraFiles.isEmpty()) {
            project.getLogger().lifecycle("📋 [JAR Packaging] Including extra files into " + jarTask.getName());

            String buildDirPath = project.getLayout().getBuildDirectory().get().getAsFile().getAbsolutePath();

            for (String filePath : extraFiles) {
                // 1. 프로젝트 기준 탐색
                File file = project.file(filePath);

                if (file.exists()) {
                    String source = "projectDir";

                    // 만약 파일이 build 디렉토리 내에 생성된 것이라면 (예: 동적 NOTICE)
                    // 파일명과 폴더 구조를 유지하여 포함한다.
                    if (file.getAbsolutePath().startsWith(buildDirPath)) {
                        String fileName = file.getName();
                        if (fileName.equals("NOTICE")) {
                            jarTask.from(file, copySpec -> copySpec.into("licenses"));
                        } else {
                            jarTask.from(file);
                        }
                        continue;
                    }

                    if (file.isDirectory()) {
                        // 디렉토리인 경우 fileTree 사용
                        project.getLogger().lifecycle("   ✅ Adding directory [" + source + "]: " + filePath);
                        jarTask.from(project.fileTree(file));
                    } else if (filePath.contains("/")) {
                        // 경로가 포함된 파일 (예: licenses/LICENSE-MIT) -> 상위 디렉토리 유지
                        String parentPath = filePath.substring(0, filePath.lastIndexOf("/"));
                        project.getLogger().lifecycle(
                                "   ✅ Adding file [" + source + "]: " + filePath + " -> " + parentPath + "/");

                        File finalFile = file;
                        jarTask.from(finalFile, copySpec -> {
                            copySpec.into(parentPath);
                        });
                    } else {
                        // 루트 레벨 파일 (예: README.md) -> 루트에 저장
                        project.getLogger().lifecycle("   ✅ Adding root file [" + source + "]: " + filePath);
                        jarTask.from(file);
                    }
                } else {
                    project.getLogger().warn("   ⚠️  File not found: " + filePath + " (checked projectDir)");
                }
            }
        }
    }

    /**
     * Configures Shadow plugin for Build mode.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 빌드 시 Shadow 플러그인을 설정합니다 (Fat JAR 생성 및 의존성 쉐이딩).
     *
     * - Fat JAR 생성
     * - implementation/runtimeOnly 의존성만 동적 쉐이딩
     *
     * <p>
     * <b>[Conditional Relocation]</b><br>
     * 프로젝트의 {@code ext.shadedPackagePrefix} 속성이 설정된 경우에만 패키지 재배치(Relocation)를 수행합니다.<br>
     * 설정 예시 (build.gradle): {@code ext { shadedPackagePrefix = "io.github.devers2.s2util.shaded" }}
     * </p>
     *
     * @param project         The Gradle project instance | Gradle 프로젝트 객체
     * @param shadowTask      Shadow JAR task | Shadow JAR 태스크
     * @param shadowExtension Shadow extension object | Shadow 확장 객체
     * @param archiveBaseName Archive base name | 아카이브 기본 이름
     * @param version         Project version | 버전
     * @param extraFiles      Set of extra files to include | 추가 파일 목록
     */
    private static void configureShadowForBuild(Project project, org.gradle.api.Task shadowTask,
            Object shadowExtension, String archiveBaseName, String version, Set<String> extraFiles) {
        try {
            info(project, "🔧 [Shadow] 빌드 모드: Fat JAR 생성 및 의존성 동적 쉐이딩을 구성합니다.",
                    "🔧 [Shadow] Build Mode: Configuring Fat JAR generation and dynamic dependency shading.");

            if (!(shadowTask instanceof com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar)) {
                warn(project, "⚠️ [Shadow] 태스크가 ShadowJar 타입이 아닙니다. 설정이 무시될 수 있습니다.",
                        "⚠️ [Shadow] Task is not of type ShadowJar. Settings may be ignored.");
                return;
            }
            com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar shadowJar = (com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar) shadowTask;

            // 로컬 프로젝트의 전이 의존성 제외 처리 (중복 방지)
            excludeTransitiveDependenciesOfLocalProjects(project, shadowJar); // 0. 아티팩트 충돌 방지 및 실행 순서 제어
            // jar 태스크의 출력 경로를 분리하여 shadowJar와 파일명이 겹치지 않게 한다. (Classifier 대신 폴더 분리)
            // 단, Gradle Plugin 프로젝트의 경우 메타데이터 유효성 검사 오류 방지를 위해 분리를 피한다.
            if (!project.getPluginManager().hasPlugin("java-gradle-plugin")) {
                project.getTasks().named("jar", org.gradle.api.tasks.bundling.Jar.class, jar -> {
                    jar.getDestinationDirectory().set(project.getLayout().getBuildDirectory().dir("libs/original"));
                });
            }

            // shadowJar 태스크 설정: 메인 아티팩트 이름 사용
            shadowJar.getArchiveBaseName().set(archiveBaseName);
            // Gradle Plugin 프로젝트의 경우 메타데이터 충돌 방지를 위해 -shaded classifier 사용
            if (project.getPluginManager().hasPlugin("java-gradle-plugin")) {
                shadowJar.getArchiveClassifier().set("shaded");
            } else {
                shadowJar.getArchiveClassifier().set("");
            }
            shadowJar.mustRunAfter(project.getTasks().named("jar"));

            // assemble이 shadowJar에 의존하도록 보장
            project.getTasks().named("assemble").configure(assemble -> assemble.dependsOn(shadowTask));

            try {
                // 0. startShadowScripts 태스크 의존성 해결 (Lazy Configuration)
                project.getTasks().configureEach(task -> {
                    if ("startShadowScripts".equals(task.getName())) {
                        task.dependsOn("jar");
                    }
                });

                // 1. 기본 설정 (Configurations) - FatJar 생성
                org.gradle.api.artifacts.Configuration runtimeClasspath = project.getConfigurations()
                        .findByName("runtimeClasspath");
                if (runtimeClasspath != null) {
                    // setConfigurations 대신 getConfigurations().add() 사용
                    // ShadowJar의 configurations는 List<FileCollection> 타입임
                    shadowJar.getConfigurations().add(runtimeClasspath);
                    info(project, "✅ [Shadow] Configurations 설정을 통해 Fat JAR 모드를 활성화했습니다.",
                            "✅ [Shadow] Fat JAR mode enabled via Configurations setting.");
                }

                // 2. 추가 파일 (licenses, META-INF, readme.md) 포함
                if (extraFiles != null && !extraFiles.isEmpty()) {
                    project.getLogger().lifecycle("📋 [Shadow JAR] Including extra files into " + shadowJar.getName());

                    for (String filePath : extraFiles) {
                        // 1. 프로젝트 기준 탐색
                        File file = project.file(filePath);

                        if (file.exists()) {
                            String source = "projectDir";

                            if (file.isDirectory()) {
                                // 디렉토리인 경우 fileTree 사용
                                info(project, "   ✅ 디렉토리 추가 [" + source + "]: " + filePath,
                                        "   ✅ Adding directory [" + source + "]: " + filePath);
                                shadowJar.from(project.fileTree(file));
                            } else if (filePath.contains("/")) {
                                // 경로가 포함된 파일 (예: licenses/LICENSE-MIT) -> 상위 디렉토리 유지
                                String parentPath = filePath.substring(0, filePath.lastIndexOf("/"));
                                project.getLogger().lifecycle(
                                        "   ✅ Adding file [" + source + "]: " + filePath + " -> " + parentPath + "/");

                                File finalFile = file;
                                shadowJar.from(finalFile, copySpec -> {
                                    copySpec.into(parentPath);
                                });
                            } else {
                                // 루트 레벨 파일 (예: README.md) -> 루트에 저장
                                info(project, "   ✅ 루트 파일 추가 [" + source + "]: " + filePath,
                                        "   ✅ Adding root file [" + source + "]: " + filePath);
                                shadowJar.from(file);
                            }
                        } else {
                            warn(project, "   ⚠️  파일을 찾을 수 없습니다: " + filePath, "   ⚠️  File not found: " + filePath);
                        }
                    }
                    info(project, "✅ [Shadow] 추가 파일 포함 완료 (" + extraFiles.size() + "개 항목)",
                            "✅ [Shadow] Extra files inclusion complete (" + extraFiles.size() + " items)");
                }

                // 4. Relocation 대상 패키지 식별 (runtimeClasspath 스캔 - api 제외)
                // 빌드 모드에서는 relocation을 하지 않음 (명시적으로 전달된 prefix만 사용)
                // 커맨드라인에서 -PshadedPackagePrefix=... 로 명시적으로 prefix를 전달한 경우에만 relocation 수행
                // ext 속성과 -PshadedPackagePrefix=... 모두 setting() 이 찾음 | Both ext and -P are found by setting()
                String prefix = shadedPackagePrefix(project);
                boolean hasExplicitPrefix = prefix != null;

                // 빌드 모드: relocation 하지 않음 (prefix가 명시적으로 전달되지 않은 경우)
                if (hasExplicitPrefix && prefix != null && !prefix.isEmpty()) {
                    // Relocate 설정
                    applyRelocations(project, shadowJar, prefix);
                } else {
                    info(project, "ℹ️ [Shadow] 빌드 모드: 패키지 재배치(Relocation)를 건너뜁니다.",
                            "ℹ️ [Shadow] Build Mode: Skipping package relocation.");
                }

                // Manifest 설정
                shadowJar.manifest(manifest -> {
                    Map<String, String> attributes = new HashMap<>();
                    attributes.put("Implementation-Title", project.getName());
                    attributes.put("Implementation-Version", version);
                    attributes.put("Built-JDK", System.getProperty("java.version"));
                    manifest.attributes(attributes);
                });

                // 중복 파일 처리 전략
                shadowJar.setDuplicatesStrategy(DuplicatesStrategy.EXCLUDE);

            } catch (Exception e) {
                warn(project, "⚠️ [Shadow] 빌드 모드 설정 중 오류: " + e.getMessage(),
                        "⚠️ [Shadow] Error during Build mode configuration: " + e.getMessage());
            }
        } catch (Exception e) {
            warn(project, "⚠️ [Shadow] 초기 설정 중 오류: " + e.getMessage(),
                    "⚠️ [Shadow] Error during initial configuration: " + e.getMessage());
        }
    }

    /**
     * Registers a task for verifying Shadow JAR stability.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Shadow JAR의 안정성 검증을 위한 {@code testArtifact} 태스크를 등록합니다.
     *
     * @param project   The Gradle project instance | Gradle 프로젝트 객체
     * @param shadowJar Shadow JAR task | Shadow JAR 태스크
     */
    private static void registerTestArtifactTask(Project project, org.gradle.api.Task shadowJar) {
        List<String> verifyClasses = new ArrayList<>();
        Object prop = setting(project, "artifactTestClassNames");
        if (prop != null) {
            if (prop instanceof Collection) {
                for (Object o : (Collection<?>) prop) {
                    if (o != null)
                        verifyClasses.add(o.toString());
                }
            } else if (prop != null) {
                String s = prop.toString();
                if (!s.isEmpty())
                    verifyClasses.add(s);
            }
        }

        if (!verifyClasses.isEmpty()) {
            // 1. 단일 또는 다중 실행 태스크 등록
            if (verifyClasses.size() == 1) {
                registerTestArtifactJavaExecTask(project, shadowJar, "testArtifact", verifyClasses.get(0));
            } else {
                // Lifecycle task
                org.gradle.api.Task rootTask = project.getTasks().maybeCreate("testArtifact");
                rootTask.setGroup("verification");
                rootTask.setDescription("Minimize가 적용된 Shadow JAR를 기반으로 등록된 모든 검증 클래스를 실행합니다.");

                // 단순 이름이 겹치는 클래스(a.Smoke, b.Smoke)는 전체 이름으로 태스크를 만든다 (같은 이름 등록 시 DuplicateTaskException)
                Map<String, Long> simpleNameCounts = verifyClasses.stream().collect(java.util.stream.Collectors
                        .groupingBy(c -> c.substring(c.lastIndexOf('.') + 1), java.util.stream.Collectors.counting()));
                for (String cls : verifyClasses) {
                    String simpleName = cls.substring(cls.lastIndexOf('.') + 1);
                    String subTaskName = "testArtifact_"
                            + (simpleNameCounts.get(simpleName) > 1 ? cls.replaceAll("[^A-Za-z0-9]", "_") : simpleName);
                    registerTestArtifactJavaExecTask(project, shadowJar, subTaskName, cls);
                    rootTask.dependsOn(subTaskName);
                }
            }

            // 2. 빌드 사이클에 통합: 'check' 태스크가 'testArtifact'에 의존하게 하여 빌드 시 자동 실행
            project.getTasks().named("check").configure(check -> check.dependsOn("testArtifact"));

            // 3. 일반 test 태스크 비활성화 (검증 클래스가 지정된 경우 'testArtifact'로 검증을 일원화)
            project.getTasks().withType(org.gradle.api.tasks.testing.Test.class).configureEach(testTask -> {
                info(project, "ℹ️ [Shadow] 'artifactTestClassNames' 설정으로 인해 일반 테스트를 비활성화하고 'testArtifact'로 대체합니다.",
                        "ℹ️ [Shadow] 'artifactTestClassNames' detected. Disabling standard 'test' task and delegating to 'testArtifact'.");
                testTask.setEnabled(false);
            });

            info(project, "✅ [Shadow] 'testArtifact' 태스크가 빌드 사이클에 등록되었습니다. (대상: " + verifyClasses + ")",
                    "✅ [Shadow] 'testArtifact' task registered to build cycle. (Targets: " + verifyClasses + ")");
        } else {
            // 가이드 로그 출력 (Cyan)
            if (isKorean()) {
                project.getLogger().lifecycle(ANSI_CYAN
                        + "📘 [가이드] 빌드 완료 후 결과물을 테스트하려면 build.gradle에 'ext.artifactTestClassNames = [\"패키지.클래스1\", \"패키지.클래스2\"]'를 설정하세요."
                        + ANSI_RESET);
                project.getLogger().lifecycle(ANSI_CYAN
                        + "   -> 설정 시 './gradlew testArtifact'를 통해 최종 JAR를 클래스패스로 하여 테스트를 실행할 수 있습니다." + ANSI_RESET);
            } else {
                project.getLogger().lifecycle(ANSI_CYAN
                        + "📘 [Guide] To test output after build, set 'ext.artifactTestClassNames = [\"package.Class1\", \"package.Class2\"]' in build.gradle."
                        + ANSI_RESET);
                project.getLogger().lifecycle(ANSI_CYAN
                        + "   -> Once set, you can run tests with built JAR as classpath via './gradlew testArtifact'."
                        + ANSI_RESET);
            }
        }
    }

    /**
     * JavaExec 기반의 검증 태스크를 내부적으로 등록한다.
     */
    private static void registerTestArtifactJavaExecTask(Project project, org.gradle.api.Task shadowJar,
            String taskName, String targetClass) {
        project.getTasks().register(taskName, JavaExec.class, task -> {
            task.setGroup("verification");
            task.setDescription("Minimize가 적용된 Shadow JAR를 기반으로 [" + targetClass + "]를 실행하여 안정성을 검증합니다.");
            task.dependsOn(shadowJar);

            // 1. Shadow JAR를 클래스패스 최우선순위로 설정
            task.setClasspath(project.files(shadowJar.getOutputs().getFiles()));

            // 2. 테스트 환경 구동을 위해 필요한 경우 Test Runtime Classpath 추가
            try {
                SourceSetContainer sourceSets = project.getExtensions().getByType(SourceSetContainer.class);
                SourceSet testSourceSet = sourceSets.getByName("test");
                task.setClasspath(task.getClasspath().plus(testSourceSet.getRuntimeClasspath()));
            } catch (Exception ignored) {
                // Test SourceSet이 없는 경우 무시
            }

            // 3. S2TestLauncher를 실행하기 위해 build-support 클래스패스 추가
            try {
                java.io.File supportJar = new java.io.File(
                        S2BuildUtils.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                task.setClasspath(task.getClasspath().plus(project.files(supportJar)));
            } catch (Exception e) {
                project.getLogger().warn("⚠️ [Shadow] S2TestLauncher 클래스패스 추가 실패: " + e.getMessage());
            }

            // 4. 실행 MainClass를 S2TestLauncher로 설정하고 타겟 클래스를 첫 번째 인자로 전달
            task.getMainClass().set("io.github.devers2.buildsupport.S2TestLauncher");
            task.setArgs(java.util.List.of(targetClass));

            // 5. 작업 시작 전 안내 로그 (Cyan 색상 적용)
            task.doFirst(t -> {
                project.getLogger()
                        .lifecycle(ANSI_CYAN
                                + "🚀 [Verification] 'built-artifact'를 클래스패스 최우선으로 하여 런타임 검증을 수행합니다. (Target: "
                                + targetClass + ")" + ANSI_RESET);
            });
        });
    }

    // ========================================================================
    // Publishing 설정 메서드
    // ========================================================================

    /**
     * Configures Maven Publication.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Maven 배포(Publication) 설정을 수행합니다.
     *
     * - maven-publish 플러그인이 적용된 경우 mavenJava Publication을 생성 및 설정
     * - Shadow 플러그인 유무에 따라 아티팩트 구성 분기
     *
     * @param project    The Gradle project instance | Gradle 프로젝트 객체
     * @param useShadow  Whether Shadow plugin is used | Shadow 플러그인 사용 여부
     * @param artifactId Artifact ID | 아티팩트 ID
     */
    private static void configurePublications(Project project, boolean useShadow, String artifactId) {
        if (!project.getPluginManager().hasPlugin("maven-publish")) {
            return;
        }

        // Gradle Plugin 프로젝트의 경우 java-gradle-plugin이 이미 Publication을 생성하므로 중복 생성을 피한다.
        if (project.getPluginManager().hasPlugin("java-gradle-plugin")) {
            info(project, "ℹ️ [배포] Gradle Plugin 프로젝트 감지됨. 별도의 'mavenJava' Publication 생성을 건너뜁니다.",
                    "ℹ️ [Publishing] Gradle Plugin project detected. Skipping 'mavenJava' Publication creation.");
            return;
        }

        project.getExtensions().configure("publishing", (org.gradle.api.publish.PublishingExtension publishing) -> {
            // "mavenJava" Publication이 이미 존재하는지 확인
            org.gradle.api.publish.maven.MavenPublication publication;
            if (publishing.getPublications().findByName("mavenJava") != null) {
                publication = (org.gradle.api.publish.maven.MavenPublication) publishing.getPublications()
                        .getByName("mavenJava");
                info(project, "ℹ️ [배포] 기존 'mavenJava' Publication을 재사용하여 설정을 업데이트합니다.",
                        "ℹ️ [Publishing] Reusing existing 'mavenJava' Publication.");
            } else {
                publication = publishing.getPublications().create("mavenJava",
                        org.gradle.api.publish.maven.MavenPublication.class);
            }

            // 공통 설정 적용
            publication.setArtifactId(artifactId);

            if (!useShadow) {
                // 1. Shadow 미사용: Standard 모드
                // - from components.java (의존성 정보 자동 포함)
                // - 이미 추가되어 있을 수 있으므로(사용자 정의 등) try-catch로 안전하게 처리
                try {
                    // 이미 SoftwareComponent가 셋팅되어 있는지 확인이 어렵으므로 추가 시도를 하고 중복 오류는 무시하거나 경고 처리
                    publication.from(project.getComponents().getByName("java"));
                } catch (Exception e) {
                    // 이미 존재하거나(중복 추가), components.java가 없는 경우
                    // 로그 레벨을 낮춰서 빌드에 지장을 주지 않도록 함 (INFO or DEBUG)
                    project.getLogger()
                            .info("ℹ️ [Publishing] components.java 추가 건너뜀 (이미 존재하거나 사용할 수 없음): " + e.getMessage());
                }
            } else {
                // 2. Shadow 사용: Shadow 모드
                // - 여기서는 빈 Publication만 생성하고 artifactId만 설정
                // - 실제 아티팩트 및 POM 설정은 configureShadowForPublish (afterEvaluate)에서 처리
                // - components.java를 사용하지 않음 (Shadow와 충돌)
            }
        });
    }

    // ========================================================================
    // 배포 리포지토리 / 서명 공통 설정 (Repository & Signing Helpers)
    // ========================================================================

    /**
     * Declares and configures the "CentralPortal" Maven repository for publishing.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Maven Central(Central Portal) 배포용 리포지토리를 선언하고 인증 정보를 설정합니다.
     * <p>
     * {@code centralUsername}/{@code centralPassword} 프로젝트 프로퍼티(gradle.properties, {@code -P} 옵션 등)에서
     * 인증 정보를 읽어옵니다. 실제 Zip 번들 업로드 로직은 {@link #configureCentralPortalPublishing(Project)}가
     * ({@link #configureProject(Project)}를 통해 자동 적용됨) 담당하므로, 이 메서드는 리포지토리 선언만 수행합니다.
     * </p>
     * <p>
     * <b>[⭐ 서명(Signing) 자동 적용]</b><br>
     * Maven Central은 서명(.asc)이 없는 아티팩트는 검증 단계에서 배포 자체를 거부하기 때문에,
     * 이 메서드는 리포지토리 등록과 함께 {@link #configurePublishSigning(Project)}를 내부적으로 자동 호출합니다.
     * 즉 이 메서드 하나만 호출하면 "CentralPortal 리포지토리 등록 + 서명 필수화 + 모든 Publication 서명"이
     * 한 번에 처리되며, 서명 설정을 깜빡해서 배포 시점에야 실패를 알게 되는 실수를 방지합니다.
     * <br>
     * {@link #configurePublishSigning(Project)}는 여전히 독립적으로도 호출 가능한 public 메서드입니다.
     * GitHub Packages({@link #configureGitHubPackagesRepository(Project, String, String)})처럼 서명을 요구하지 않는
     * 리포지토리만 사용할 때는 서명을 강제하고 싶지 않을 수 있으므로, 이 메서드에 묶지 않고 별도로 유지했습니다.
     * 다만 이 메서드를 호출한 프로젝트에서 {@code configurePublishSigning}을 별도로 다시 호출해도 무방합니다.
     * (동일 프로젝트에 대해 중복 적용되지 않도록 {@link #configurePublishSigning(Project)} 내부에서 1회만
     * 적용되도록 방어되어 있습니다.)
     * </p>
     * <p>
     * <b>[사용 예시 - build.gradle.kts]</b>
     * </p>
     *
     * <pre>{@code
     * publishing {
     *     publications {
     *         create<MavenPublication>("mavenJava") {
     *             from(components["java"])
     *             pom { ... } // 라이선스/개발자/SCM 정보는 프로젝트별로 명시적으로 선언
     *         }
     *     }
     * }
     * // 리포지토리 등록 + 서명 필수화 + 서명 적용까지 한 번에 처리됨
     * S2BuildUtils.configureCentralPortalRepository(project)
     * }</pre>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void configureCentralPortalRepository(Project project) {
        if (!project.getPluginManager().hasPlugin("maven-publish")) {
            warn(project, "⚠️ [배포] 'maven-publish' 플러그인이 없어 CentralPortal 리포지토리 설정을 건너뜁니다.",
                    "⚠️ [Publishing] 'maven-publish' plugin not found. Skipping CentralPortal repository setup.");
            return;
        }

        project.getExtensions().configure(org.gradle.api.publish.PublishingExtension.class, publishing -> {
            publishing.getRepositories().maven(maven -> {
                maven.setName("CentralPortal");
                // Central Portal Zip Bundle Upload API (v1)
                // publishingType → AUTOMATIC : 자동 배포, USER_MANAGED : 사용자 관리 배포 (수동 승인/배포 필요 시)
                maven.setUrl(
                        URI.create("https://central.sonatype.com/api/v1/publisher/upload?publishingType=USER_MANAGED"));
                maven.credentials(credentials -> {
                    Object username = project.findProperty("centralUsername");
                    Object password = project.findProperty("centralPassword");
                    credentials.setUsername(username != null ? username.toString() : null);
                    credentials.setPassword(password != null ? password.toString() : null);
                });
            });
        });

        info(project, "✅ [배포] 'CentralPortal' 리포지토리가 설정되었습니다.",
                "✅ [Publishing] 'CentralPortal' repository configured.");

        // Central Portal은 서명 없는 아티팩트를 거부하므로, 여기서 서명 설정까지 자동으로 마친다.
        configurePublishSigning(project);
    }

    /**
     * Declares and configures the "s2-packages" GitHub Packages Maven repository for publishing.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * GitHub Packages({@code s2-packages}) 배포용 리포지토리를 선언하고 인증 정보를 설정합니다.
     * <p>
     * 인증 정보는 {@code gpr.user}/{@code gpr.key} 프로젝트 프로퍼티를 우선 사용하고, 없으면
     * {@code GITHUB_ACTOR}/{@code GITHUB_TOKEN} 환경 변수를 사용합니다 (GitHub Actions 등 CI 환경 대응).
     * 계산된 값은 {@code REPO_BASE_URL}/{@code GITHUB_USER}/{@code GITHUB_TOKEN}이라는 이름으로
     * 루트 프로젝트의 확장 프로퍼티(ext)에 저장되며, 이 값들은 {@link MavenPublishStrategy}(중복 배포 방지)와
     * {@link #determineSourceJarStatus(Project)}(공개/비공개 리포지토리에 따른 소스 JAR 생성 여부 판단)에서 사용됩니다.
     * </p>
     * <p>
     * ※ 리포지토리 이름은 항상 {@code "s2-packages"}로 고정됩니다. 이 이름이어야
     * {@link MavenPublishStrategy#configureSmartPublishing(Project)}의 "이미 배포된 아티팩트 스킵" 로직이 적용됩니다.
     * </p>
     *
     * @param project   The Gradle project instance | Gradle 프로젝트 객체
     * @param repoOwner GitHub repository owner (e.g. "devershq") | GitHub 리포지토리 소유자
     * @param repoName  GitHub repository name (e.g. "s2-util") | GitHub 리포지토리 이름
     */
    public static void configureGitHubPackagesRepository(Project project, String repoOwner, String repoName) {
        if (!project.getPluginManager().hasPlugin("maven-publish")) {
            warn(project, "⚠️ [배포] 'maven-publish' 플러그인이 없어 s2-packages 리포지토리 설정을 건너뜁니다.",
                    "⚠️ [Publishing] 'maven-publish' plugin not found. Skipping s2-packages repository setup.");
            return;
        }

        String repoBaseUrl = "https://maven.pkg.github.com/" + repoOwner + "/" + repoName;

        Object userProperty = project.findProperty("gpr.user");
        String githubUser = userProperty != null ? userProperty.toString() : System.getenv("GITHUB_ACTOR");

        Object keyProperty = project.findProperty("gpr.key");
        String githubToken = keyProperty != null ? keyProperty.toString() : System.getenv("GITHUB_TOKEN");

        // MavenPublishStrategy / determineSourceJarStatus가 참조하는 rootProject ext 프로퍼티 설정
        Project rootProject = project.getRootProject();
        rootProject.getExtensions().getExtraProperties().set("REPO_BASE_URL", repoBaseUrl);
        rootProject.getExtensions().getExtraProperties().set("GITHUB_USER", githubUser);
        rootProject.getExtensions().getExtraProperties().set("GITHUB_TOKEN", githubToken);

        project.getExtensions().configure(org.gradle.api.publish.PublishingExtension.class, publishing -> {
            publishing.getRepositories().maven(maven -> {
                maven.setName("s2-packages");
                maven.setUrl(URI.create(repoBaseUrl));
                maven.credentials(credentials -> {
                    credentials.setUsername(githubUser);
                    credentials.setPassword(githubToken);
                });
            });
        });

        info(project, "✅ [배포] 's2-packages' 리포지토리가 설정되었습니다: " + repoBaseUrl,
                "✅ [Publishing] 's2-packages' repository configured: " + repoBaseUrl);
    }

    /**
     * Configures GPG signing so that it is only required for publishing tasks, and signs all publications.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 배포(publish) 관련 태스크가 실행될 때만 GPG 서명을 필수로 요구하도록 설정하고, 모든 Publication에 서명합니다.
     * <p>
     * 일반 빌드(build, test 등)에서는 서명을 건너뛰어 GPG 키가 없는 로컬 개발 환경에서도 빌드가 가능하도록 합니다.
     * 이미 등록된 Publication뿐 아니라, 이 메서드 호출 이후에 등록되는 Publication에도 반응적으로 서명이 적용됩니다.
     * </p>
     * <p>
     * <b>[중복 호출 안전]</b><br>
     * {@link #configureCentralPortalRepository(Project)}가 이 메서드를 내부적으로 자동 호출하므로,
     * 같은 프로젝트에서 이 메서드가 여러 경로로 중복 호출될 수 있습니다. 두 번째 호출부터는 Sign 태스크가
     * 중복 등록(예: {@code DuplicateTaskException})되는 것을 막기 위해 조용히 무시됩니다.
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void configurePublishSigning(Project project) {
        if (!project.getPluginManager().hasPlugin("signing")
                || !project.getPluginManager().hasPlugin("maven-publish")) {
            warn(project, "⚠️ [배포] 'signing' 또는 'maven-publish' 플러그인이 없어 서명 설정을 건너뜁니다.",
                    "⚠️ [Publishing] 'signing' or 'maven-publish' plugin not found. Skipping signing setup.");
            return;
        }

        // 동일 프로젝트에 대한 중복 호출 방지 (예: configureCentralPortalRepository의 자동 호출 + 사용자의 명시적 재호출)
        String duplicateGuardKey = "__s2BuildSupport_publishSigningConfigured";
        if (project.getExtensions().getExtraProperties().has(duplicateGuardKey)) {
            project.getLogger().debug("ℹ️ [Publishing] configurePublishSigning() 중복 호출 감지 - 건너뜁니다.");
            return;
        }
        project.getExtensions().getExtraProperties().set(duplicateGuardKey, true);

        org.gradle.api.publish.PublishingExtension publishing = project.getExtensions()
                .getByType(org.gradle.api.publish.PublishingExtension.class);

        project.getExtensions().configure(org.gradle.plugins.signing.SigningExtension.class, signing -> {
            // Maven Central(CentralPortal)로 올릴 때만 서명 필수 (그 외 일반 빌드에서는 건너뜀)
            // publishToMavenLocal 은 내 PC 에만 쓰므로, GitHub Packages(devershq/packages 등)는 서명을 요구하지 않으므로 필수가 아님 —
            // 서명 키가 없으면 서명 없이 올라가고, 있으면 서명도 함께 올라간다
            // | Required only for Maven Central; not for publishToMavenLocal or GitHub Packages (signed only if a key is configured)
            signing.setRequired((java.util.concurrent.Callable<Boolean>) () -> project.getGradle().getTaskGraph()
                    .getAllTasks().stream()
                    .anyMatch(t -> t instanceof org.gradle.api.publish.maven.tasks.PublishToMavenRepository publish
                            && publish.getRepository() != null
                            && "CentralPortal".equals(publish.getRepository().getName())));
            // 현재 등록된 Publication은 물론, 이후 추가되는 Publication에도 반응적으로 서명 적용
            publishing.getPublications().all(signing::sign);
        });

        info(project, "✅ [배포] 서명(Signing) 설정이 완료되었습니다.", "✅ [Publishing] Signing configuration complete.");
    }

    /**
     * Registers the standard publishable artifacts for a library: a Javadoc JAR always, and a
     * sources JAR when {@link #determineSourceJarStatus(Project)} allows it.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 라이브러리 배포용 표준 아티팩트를 등록합니다: Javadoc JAR는 항상, 소스 JAR는
     * {@link #determineSourceJarStatus(Project)} 판단에 따라 생성합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void configurePublishArtifacts(Project project) {
        if (!project.getPluginManager().hasPlugin("java")) {
            warn(project, "⚠️ [배포 아티팩트] 'java' 플러그인이 없어 Javadoc/소스 JAR 설정을 건너뜁니다.",
                    "⚠️ [Publish Artifacts] 'java' plugin not found. Skipping Javadoc/Sources JAR setup.");
            return;
        }

        project.getExtensions().configure(org.gradle.api.plugins.JavaPluginExtension.class, java -> {
            java.withJavadocJar();
            if (determineSourceJarStatus(project)) {
                java.withSourcesJar();
            }
        });
    }

    /**
     * Computes the artifact-id suffix derived from {@code javaVersion}/{@code baselineJavaVersion}
     * (adds {@code -java<N>} when they differ from each other) and the {@code variantId} of each
     * feature in {@code activeFeatures} (looked up via {@code dynamicSourceInfoMap}). All four
     * properties are looked up on the project itself first, then the root project.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@code javaVersion}과 {@code baselineJavaVersion}이 다르면 {@code -java<N>} 접미사를,
     * {@code activeFeatures}에 포함된 각 기능의 {@code variantId}({@code dynamicSourceInfoMap}에서 조회)를
     * 이어붙여 아티팩트 ID 접미사를 계산합니다. 네 프로퍼티 모두 프로젝트 자신 → 루트 프로젝트 순으로 조회합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @return Computed artifact-id suffix, or an empty string if none applies | 계산된 아티팩트 ID 접미사, 없으면 빈 문자열
     */
    @SuppressWarnings("unchecked")
    public static String computeArtifactSuffix(Project project) {
        StringBuilder suffix = new StringBuilder();

        JavaVersion javaVersion = findProperty(project, "javaVersion", JavaVersion.class, null);
        JavaVersion baselineJavaVersion = findProperty(project, "baselineJavaVersion", JavaVersion.class, javaVersion);
        if (javaVersion != null && !javaVersion.equals(baselineJavaVersion)) {
            suffix.append("-java").append(javaVersion.getMajorVersion());
        }

        Set<String> activeFeatures = findProperty(project, "activeFeatures", Set.class,
                java.util.Collections.emptySet());
        Map<String, Map<String, Object>> dynamicSourceInfoMap = findProperty(project, "dynamicSourceInfoMap", Map.class,
                java.util.Collections.emptyMap());
        for (String feature : activeFeatures) {
            Map<String, Object> info = dynamicSourceInfoMap.get(feature);
            Object variantId = info != null ? info.get("variantId") : null;
            if (variantId != null) {
                suffix.append("-").append(variantId);
            }
        }

        return suffix.toString();
    }

    /**
     * Computes the artifact-id suffix via {@link #computeArtifactSuffix(Project)} and applies it to
     * {@code base.archivesName} (i.e. {@code <projectName><suffix>}). No-op (with a warning) if the
     * {@code base} plugin (implied by {@code java}/{@code java-library}/{@code application}, ...) is
     * not applied.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@link #computeArtifactSuffix(Project)}로 계산한 접미사를 {@code base.archivesName}
     * ({@code <프로젝트명><접미사>})에 적용합니다. {@code base} 플러그인이 없으면 경고만 남기고 아무 동작도 하지 않습니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void applyArtifactIdSuffix(Project project) {
        String suffix = computeArtifactSuffix(project);
        try {
            project.getExtensions().getByType(org.gradle.api.plugins.BasePluginExtension.class)
                    .getArchivesName().set(project.getName() + suffix);
        } catch (Exception e) {
            warn(project, "⚠️ [아티팩트 ID] 'base' 플러그인이 없어 archivesName 설정을 건너뜁니다.",
                    "⚠️ [Artifact ID] 'base' plugin not found. Skipping archivesName setup.");
        }
    }

    /**
     * Fills in the license (Apache 2.0), developer, and SCM metadata that Maven Central requires on
     * every published POM, leaving only {@code name}/{@code description}/{@code url} to vary per
     * project. Uses the plugin author's own developer info as the default; see the overload below
     * to supply different developer info. SCM connection URLs are derived from {@code repoUrl}
     * (assumed to be an {@code https://github.com/<owner>/<repo>} URL).
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Maven Central이 모든 배포 POM에 요구하는 라이선스(Apache 2.0)/개발자/SCM 메타데이터를 채워주며,
     * 프로젝트마다 다른 {@code name}/{@code description}/{@code url}만 남깁니다. 개발자 정보는 플러그인
     * 저자(devers2) 기본값을 사용합니다. 다른 개발자 정보가 필요하면 아래 오버로드를 사용하세요.
     * SCM 연결 URL은 {@code repoUrl}({@code https://github.com/<owner>/<repo>} 형식 가정)에서 유도합니다.
     *
     * @param publication The Maven publication to configure | 설정할 Maven Publication
     * @param name        POM {@code <name>} | POM {@code <name>}
     * @param description POM {@code <description>} | POM {@code <description>}
     * @param repoUrl     GitHub repository URL, e.g. {@code https://github.com/devershq/s2-util} | GitHub 리포지토리 URL
     */
    public static void applyStandardPom(org.gradle.api.publish.maven.MavenPublication publication, String name,
            String description, String repoUrl) {
        applyStandardPom(publication, name, description, repoUrl, "devers2", "이승수", "eseungsu.dev@gmail.com",
                "devers2");
    }

    /**
     * Same as {@link #applyStandardPom(MavenPublication, String, String, String)} but with explicit
     * developer information, for projects maintained by someone other than the plugin's default author.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@link #applyStandardPom(MavenPublication, String, String, String)}와 동일하나, 기본 저자가 아닌
     * 다른 관리자가 유지보수하는 프로젝트를 위해 개발자 정보를 명시적으로 받습니다.
     *
     * @param publication    The Maven publication to configure | 설정할 Maven Publication
     * @param name           POM {@code <name>} | POM {@code <name>}
     * @param description    POM {@code <description>} | POM {@code <description>}
     * @param repoUrl        GitHub repository URL | GitHub 리포지토리 URL
     * @param developerId    POM developer id | POM 개발자 id
     * @param developerName  POM developer name | POM 개발자 이름
     * @param developerEmail POM developer email | POM 개발자 이메일
     * @param organization   POM developer organization (also used to derive {@code organizationUrl}) | POM 개발자 조직명 ({@code organizationUrl} 유도에도 사용)
     */
    public static void applyStandardPom(org.gradle.api.publish.maven.MavenPublication publication, String name,
            String description, String repoUrl,
            String developerId, String developerName, String developerEmail, String organization) {
        String cleanRepoUrl = repoUrl.endsWith("/") ? repoUrl.substring(0, repoUrl.length() - 1) : repoUrl;
        String hostPath = cleanRepoUrl.replaceFirst("^https?://", "");

        publication.pom(pom -> {
            pom.getName().set(name);
            pom.getDescription().set(description);
            pom.getUrl().set(cleanRepoUrl);
            pom.licenses(licenses -> licenses.license(license -> {
                license.getName().set("The Apache License, Version 2.0");
                license.getUrl().set("http://www.apache.org/licenses/LICENSE-2.0.txt");
            }));
            pom.developers(developers -> developers.developer(developer -> {
                developer.getId().set(developerId);
                developer.getName().set(developerName);
                developer.getEmail().set(developerEmail);
                developer.getOrganization().set(organization);
                developer.getOrganizationUrl().set("https://github.com/" + organization);
            }));
            pom.scm(scm -> {
                scm.getConnection().set("scm:git:git://" + hostPath + ".git");
                scm.getDeveloperConnection().set("scm:git:ssh://" + hostPath + ".git");
                scm.getUrl().set(cleanRepoUrl);
            });
        });
    }

    /**
     * One-call convenience for the common case: a Java library that publishes a single
     * {@code "mavenJava"} publication to Maven Central via Central Portal. Internally composes,
     * in this order: {@link #applyArtifactIdSuffix(Project)}, {@link #configureJavaCompatibility(Project)},
     * {@link #configurePublishArtifacts(Project)}, a {@code "mavenJava"} {@code MavenPublication}
     * built from the {@code java} software component and finished with
     * {@link #applyStandardPom(MavenPublication, String, String, String)}, and
     * {@link #configureCentralPortalRepository(Project)} (which also configures signing).
     * <p>
     * Deliberately does <b>not</b> call {@link #configureProject(Project)} (dynamic feature/packaging
     * setup) or {@link #configureTestDefaults(Project)} — those are orthogonal concerns every
     * subproject needs regardless of how (or whether) it publishes, so callers still invoke them
     * separately. Projects that publish elsewhere (e.g. {@link #configureGitHubPackagesRepository})
     * or need only some of these pieces (e.g. a {@code java-gradle-plugin} project with its own
     * {@code pluginMaven}/marker publications) should compose the individual methods instead of
     * calling this one.
     * </p>
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 가장 흔한 경우 — {@code "mavenJava"} 하나만 만들어서 Central Portal로 Maven Central에 배포하는
     * Java 라이브러리 — 를 위한 원콜(one-call) 편의 메서드입니다. 내부적으로 다음을 이 순서로 조합합니다:
     * {@link #applyArtifactIdSuffix(Project)}, {@link #configureJavaCompatibility(Project)},
     * {@link #configurePublishArtifacts(Project)}, {@code java} 소프트웨어 컴포넌트로 구성하고
     * {@link #applyStandardPom(MavenPublication, String, String, String)}로 마무리한 {@code "mavenJava"}
     * {@code MavenPublication}, {@link #configureCentralPortalRepository(Project)}(서명 설정 포함).
     * <p>
     * {@link #configureProject(Project)}(동적 기능/패키징 설정)와 {@link #configureTestDefaults(Project)}는
     * 호출하지 않습니다 — 배포 방식과 무관하게 모든 서브 프로젝트가 필요로 하는 별개의 관심사이므로 호출자가
     * 여전히 따로 호출해야 합니다. GitHub Packages 등 다른 곳에 배포하거나(예: {@link #configureGitHubPackagesRepository})
     * 이 중 일부만 필요한 프로젝트(예: 자체 {@code pluginMaven}/marker Publication을 쓰는
     * {@code java-gradle-plugin} 프로젝트)는 이 메서드 대신 개별 메서드들을 직접 조합해서 사용해야 합니다.
     * </p>
     *
     * @param project     The Gradle project instance | Gradle 프로젝트 객체
     * @param name        POM {@code <name>} | POM {@code <name>}
     * @param description POM {@code <description>} | POM {@code <description>}
     * @param repoUrl     GitHub repository URL, e.g. {@code https://github.com/devershq/s2-util} | GitHub 리포지토리 URL
     */
    public static void configureLibraryPublishing(Project project, String name, String description, String repoUrl) {
        if (!project.getPluginManager().hasPlugin("maven-publish")) {
            warn(project, "⚠️ [배포] 'maven-publish' 플러그인이 없어 라이브러리 배포 설정을 건너뜁니다.",
                    "⚠️ [Publishing] 'maven-publish' plugin not found. Skipping library publishing setup.");
            return;
        }

        applyArtifactIdSuffix(project);
        configureJavaCompatibility(project);
        configurePublishArtifacts(project);

        project.getExtensions().configure(org.gradle.api.publish.PublishingExtension.class, publishing -> publishing
                .getPublications().create("mavenJava", org.gradle.api.publish.maven.MavenPublication.class, pub -> {
                    pub.from(project.getComponents().getByName("java"));
                    applyStandardPom(pub, name, description, repoUrl);
                }));

        configureCentralPortalRepository(project);
    }

    /**
     * Configures Shadow plugin for Publishing mode.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 배포 시 Shadow 플러그인을 설정합니다.
     *
     * - 표준 JAR 생성
     * - implementation/runtimeOnly 의존성만 동적 쉐이딩 후 jar에 소스 포함
     * - api 의존성은 pom에만 추가
     *
     * <p>
     * <b>[Conditional Relocation]</b><br>
     * 프로젝트의 {@code ext.shadedPackagePrefix} 속성이 설정된 경우에만 패키지 재배치(Relocation)를 수행합니다.<br>
     * 설정 예시 (build.gradle): {@code ext { shadedPackagePrefix = "io.github.devers2.s2util.shaded" }}
     * </p>
     *
     * @param project         The Gradle project instance | Gradle 프로젝트 객체
     * @param shadowTask      Shadow JAR task | Shadow JAR 태스크
     * @param shadowExtension Shadow extension object | Shadow 확장 객체
     * @param archiveBaseName Archive base name | 아카이브 기본 이름
     * @param version         Project version | 버전
     * @param extraFiles      Set of extra files to include | 추가 파일 목록
     */
    private static void configureShadowForPublish(Project project, org.gradle.api.Task shadowTask,
            Object shadowExtension, String archiveBaseName, String version, Set<String> extraFiles) {
        try {
            info(project, "🔧 [Shadow] 배포 모드: 표준 JAR 생성 및 의존성 동적 쉐이딩을 구성합니다.",
                    "🔧 [Shadow] Publishing Mode: Configuring standard JAR generation and dynamic dependency shading.");

            if (!(shadowTask instanceof com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar)) {
                return;
            }
            com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar shadowJar = (com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar) shadowTask;

            // 로컬 프로젝트의 전이 의존성 제외 처리 (중복 방지)
            excludeTransitiveDependenciesOfLocalProjects(project, shadowJar); // 0. 아티팩트 충돌 방지 및 실행 순서 제어

            // 배포 모드: runtimeClasspath를 채워 넣는다 (implementation/runtimeOnly는 재배치되어 JAR에 포함되고,
            // api는 아래 dependencies{ exclude ... } 블록에서 걸러진다). Build 모드(configureShadowForBuild)와
            // 동일하게 getConfigurations()에 runtimeClasspath를 채워야, 뒤따르는 "api만 제외" 로직이 실제로
            // 걸러낼 대상을 가지게 된다.
            // [중요] getConfigurations()는 List가 아니라 SetProperty<Configuration>이라 clear()가 아닌 empty()로
            // 초기화해야 하며, doFirst(태스크 실행 시점)에서 호출하면 "property 'configurations' is final and
            // cannot be changed any further" 예외가 발생한다 (Gradle이 태스크 실행 시작 시점에 Property를
            // finalize하기 때문, 실제 배포 파이프라인을 실행해서 확인함). configureShadowForPublish 자체가 이미
            // project.afterEvaluate 콜백 안에서 실행되므로 설정 시점(Configuration Phase)에 바로 반영하면 안전하다.
            try {
                org.gradle.api.artifacts.Configuration runtimeClasspathForPublish = project.getConfigurations()
                        .findByName("runtimeClasspath");
                shadowJar.getConfigurations().empty();
                if (runtimeClasspathForPublish != null) {
                    shadowJar.getConfigurations().add(runtimeClasspathForPublish);
                }
                info(project, "✅ [Shadow] 배포 모드: configurations을 runtimeClasspath로 초기화했습니다 (api 제외 예정).",
                        "✅ [Shadow] Publishing Mode: Initialized configurations with runtimeClasspath (api excluded later).");
            } catch (Exception e) {
                warn(project, "⚠️ [Shadow] configurations 초기화 실패: " + e.getMessage(),
                        "⚠️ [Shadow] Failed to initialize configurations: " + e.getMessage());
            }

            // jar 태스크의 출력 경로를 분리하여 shadowJar와 파일명이 겹치지 않게 한다. (Classifier 대신 폴더 분리)
            // 단, Gradle Plugin 프로젝트의 경우 메타데이터 유효성 검사 오류 방지를 위해 분리를 피한다.
            if (!project.getPluginManager().hasPlugin("java-gradle-plugin")) {
                project.getTasks().named("jar", org.gradle.api.tasks.bundling.Jar.class, jar -> {
                    jar.getDestinationDirectory().set(project.getLayout().getBuildDirectory().dir("libs/original"));
                });
            }

            // Shadow JAR 기본 설정
            shadowJar.getArchiveBaseName().set(archiveBaseName);
            // Gradle Plugin 프로젝트의 경우 메타데이터 충돌 방지를 위해 -shaded classifier 사용
            if (project.getPluginManager().hasPlugin("java-gradle-plugin")) {
                shadowJar.getArchiveClassifier().set("shaded");
            } else {
                shadowJar.getArchiveClassifier().set("");
            }

            // Shadow 9에서는 기본적으로 main 소스셋과 runtimeClasspath가 이미 포함됨
            // 추가 파일 (licenses, META-INF, readme.md) 포함
            // ShadowJar는 Jar(AbstractCopyTask)를 상속하므로 CopySpec API(from 등)를 직접 호출할 수 있다.
            if (extraFiles != null && !extraFiles.isEmpty()) {
                try {
                    info(project, "📋 [Shadow 배포] 추가 파일을 포함합니다: " + shadowJar.getName(),
                            "📋 [Shadow Publish] Including extra files into " + shadowJar.getName());

                    for (String filePath : extraFiles) {
                        // 1. 프로젝트 기준 탐색
                        File file = project.file(filePath);

                        if (file.exists()) {
                            String source = "projectDir";

                            if (file.isDirectory()) {
                                // 디렉토리인 경우 fileTree 사용
                                info(project, "   ✅ 디렉토리 추가 [" + source + "]: " + filePath,
                                        "   ✅ Adding directory [" + source + "]: " + filePath);
                                shadowJar.from(project.fileTree(file));
                            } else if (filePath.contains("/")) {
                                // 경로가 포함된 파일 (예: licenses/LICENSE-MIT) -> 상위 디렉토리 유지
                                String parentPath = filePath.substring(0, filePath.lastIndexOf("/"));
                                info(project, "   ✅ 파일 추가 [" + source + "]: " + filePath + " -> " + parentPath + "/",
                                        "   ✅ Adding file [" + source + "]: " + filePath + " -> " + parentPath + "/");

                                File finalFile = file;
                                shadowJar.from(finalFile, copySpec -> copySpec.into(parentPath));
                            } else {
                                // 루트 레벨 파일 (예: README.md) -> 루트에 저장
                                info(project, "   ✅ 루트 파일 추가 [" + source + "]: " + filePath,
                                        "   ✅ Adding root file [" + source + "]: " + filePath);
                                shadowJar.from(file);
                            }
                        } else {
                            warn(project, "   ⚠️  파일을 찾을 수 없습니다: " + filePath, "   ⚠️  File not found: " + filePath);
                        }
                    }
                } catch (Exception e) {
                    warn(project, "⚠️  [Shadow] 추가 파일 포함 중 오류: " + e.getMessage(),
                            "⚠️  [Shadow] Error including extra files: " + e.getMessage());
                }
            }

            // Shadow 9에서는 기본적으로 runtimeClasspath가 포함되므로
            // api 의존성은 exclude하여 shaded되지 않도록 하고, relocate로 implementation/runtimeOnly만 정밀하게 제어

            // 2. Api 의존성 Artifact 식별 및 ShadowExclude
            // Shadow Plugin의 dependencies 블록을 사용하여 API 의존성을 명확히 제외
            if (shadedPackagePrefix(project) != null) {
                shadowJar.dependencies(dependenciesSpec -> {
                    try {
                        // api 설정 Resolve (transitive=true, JAVA_RUNTIME)
                        Set<String> apiArtifactIdsForExclude = new java.util.HashSet<>();
                        try {
                            org.gradle.api.artifacts.Configuration apiConfigForExclude = project.getConfigurations()
                                    .findByName("api");
                            if (apiConfigForExclude != null) {
                                org.gradle.api.artifacts.Configuration resolvableApi = project.getConfigurations()
                                        .detachedConfiguration();
                                resolvableApi.getDependencies().addAll(apiConfigForExclude.getAllDependencies());

                                resolvableApi.attributes(attrs -> {
                                    attrs.attribute(
                                            org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
                                            project.getObjects().named(org.gradle.api.attributes.Usage.class,
                                                    org.gradle.api.attributes.Usage.JAVA_RUNTIME));
                                });
                                resolvableApi.setTransitive(true);

                                for (ResolvedArtifact artifact : resolvableApi.getResolvedConfiguration()
                                        .getResolvedArtifacts()) {
                                    apiArtifactIdsForExclude.add(artifact.getModuleVersion().getId().getGroup() + ":"
                                            + artifact.getModuleVersion().getId().getName());
                                }
                            }
                        } catch (Exception e) {
                            // Fallback
                            org.gradle.api.artifacts.Configuration apiConfigFallback = project.getConfigurations()
                                    .findByName("api");
                            if (apiConfigFallback != null) {
                                for (org.gradle.api.artifacts.Dependency dep : apiConfigFallback.getAllDependencies()) {
                                    if (dep.getGroup() != null && dep.getName() != null)
                                        apiArtifactIdsForExclude.add(dep.getGroup() + ":" + dep.getName());
                                }
                            }
                        }

                        // Spec을 통한 제외: Shadow는 내부적으로 ResolvedDependency를 사용하므로 Spec<ResolvedDependency>로 매칭
                        dependenciesSpec.exclude(
                                (org.gradle.api.specs.Spec<org.gradle.api.artifacts.ResolvedDependency>) dependency -> {
                                    String id = dependency.getModuleGroup() + ":" + dependency.getModuleName();
                                    // API 의존성 집합에 포함되면 제외 (true 반환 시 exclude됨)
                                    return apiArtifactIdsForExclude.contains(id);
                                });

                        info(project,
                                "✅ [Shadow] API 의존성(전이 포함) " + apiArtifactIdsForExclude.size()
                                        + "개를 Shadow JAR에서 제외했습니다.",
                                "✅ [Shadow] Excluded " + apiArtifactIdsForExclude.size()
                                        + " API dependencies (including transitive) from Shadow JAR.");

                    } catch (Exception e) {
                        warn(project, "⚠️ [Shadow] API 제외 설정(dependencies) 중 오류: " + e.getMessage(),
                                "⚠️ [Shadow] Error during API exclusion (dependencies): " + e.getMessage());
                    }
                });
            }

            // 1. Relocation 대상 패키지 식별 (runtimeClasspath 스캔 - api 제외)
            // ext.shadedPackagePrefix 가 있고 비어있지 않을 때만 Relocate 진행
            if (setting(project, "shadedPackagePrefix") != null) {
                String prefix = shadedPackagePrefix(project);

                // 빈 문자열이면 relocation 수행 안 함
                if (prefix != null) {
                    applyRelocations(project, shadowJar, prefix);
                } else {
                    info(project, "ℹ️ [Shadow] 'shadedPackagePrefix' 속성이 비어있어 재배치를 건너뜁니다.",
                            "ℹ️ [Shadow] 'shadedPackagePrefix' property is empty, skipping relocation.");
                }
            } else {
                info(project, "ℹ️ [Shadow] 'shadedPackagePrefix' 속성이 없어 재배치를 건너뜁니다.",
                        "ℹ️ [Shadow] 'shadedPackagePrefix' property not found, skipping relocation.");
            }

            // Manifest 설정
            shadowJar.manifest(manifest -> {
                Map<String, String> attributes = new HashMap<>();
                attributes.put("Implementation-Title", project.getName());
                attributes.put("Implementation-Version", version);
                attributes.put("Built-JDK", System.getProperty("java.version"));
                manifest.attributes(attributes);
            });

            // 중복 파일 처리 전략
            shadowJar.setDuplicatesStrategy(DuplicatesStrategy.EXCLUDE);

        } catch (Exception e) {
            project.getLogger().warn("⚠️  [Shadow] 배포 모드 설정 중 오류: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * Configures publishing for Shadow.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Shadow 사용 시의 배포(Publishing) 설정을 수행합니다.
     * <p>
     * 1. Shadow JAR를 메인 아티팩트로 사용합니다 (-all 접미사 제거).
     * 2. {@code implementation}/{@code runtimeOnly} 의존성은 POM에서 제외합니다.
     * 3. {@code api} 의존성은 POM에 수동으로 추가합니다.
     * 4. Gradle Module Metadata(.module)는 만들지 않습니다 ({@code java} component 기준이라 위 아티팩트·의존성과 맞지 않음).
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    private static void configurePublishingForShadow(Project project) {
        // 배포하지 않는 Shadow 프로젝트(maven-publish 없음)는 PublishingExtension 이 없어 설정 단계에서 실패하므로 건너뛴다
        if (!project.getPluginManager().hasPlugin("maven-publish")) {
            return;
        }
        project.getExtensions().configure(org.gradle.api.publish.PublishingExtension.class, publishing -> {
            // "mavenJava" 명칭을 가진 Publication에 대해서만 Shadow 설정을 적용한다.
            // (java-gradle-plugin 등에서 자동 생성하는 "pluginMaven" 등과의 충돌 방지)
            publishing.getPublications().withType(org.gradle.api.publish.maven.MavenPublication.class)
                    .configureEach(publication -> {
                        if (!"mavenJava".equals(publication.getName())) {
                            return;
                        }

                        // from(components.java) 로 만든 Publication(configureLibraryPublishing 등)의 아티팩트를 shadowJar 로 바꾸면
                        // Gradle Module Metadata 생성이 "an artifact from the 'java' component has been removed" 로 실패한다.
                        // 의존성 정보는 아래 POM 재작성(api 만 compile 로)이 담당하므로, 이 Publication 은 module metadata 를 만들지 않는다
                        // (메타데이터가 남으면 Gradle 소비자는 POM 대신 component 의 원래 의존성·아티팩트를 보게 됨)
                        project.getTasks().withType(org.gradle.api.publish.tasks.GenerateModuleMetadata.class)
                                .configureEach(task -> {
                                    if (task.getPublication().getOrNull() == publication) {
                                        task.setEnabled(false);
                                    }
                                });

                        // 기존 아티팩트 제거
                        publication.getArtifacts().clear();

                        // Shadow JAR를 메인 아티팩트로 사용 (Lazy Configuration 사용)
                        try {
                            publication.artifact(project.getTasks().named("shadowJar"));
                        } catch (Exception e) {
                            warn(project, "⚠️ [Shadow] shadowJar 태스크를 찾을 수 없습니다.",
                                    "⚠️ [Shadow] shadowJar task not found.");
                        }

                        // Sources JAR 처리 (Lazy Configuration 사용)
                        try {
                            org.gradle.api.tasks.TaskProvider<?> sourcesJarProvider = project.getTasks()
                                    .named("sourcesJar");

                            // 원격 리포지토리 공개 여부 확인
                            // 소스 JAR 생성 여부 결정 (Unified Logic)
                            // 이미 determineSourceJarStatus에 의해 rootProject.ext.enableSourceJar가 설정되어 있을 것이나,
                            // Shadow 플러그인 컨텍스트에서 다시 한 번 확인하거나 값을 가져옴.
                            boolean enableSourceJar = false;
                            if (project.getRootProject().getExtensions().getExtraProperties().has("enableSourceJar")) {
                                enableSourceJar = (boolean) project.getRootProject().getExtensions()
                                        .getExtraProperties().get("enableSourceJar");
                            } else {
                                // 만약 설정이 안되어 있다면(순서 문제 등), 다시 계산
                                enableSourceJar = determineSourceJarStatus(project);
                            }

                            if (enableSourceJar) {
                                publication.artifact(sourcesJarProvider);
                            }

                        } catch (org.gradle.api.UnknownTaskException e) {
                            // sourcesJar 태스크가 없으면 무시
                        }

                        // Javadoc JAR 추가 (Lazy Configuration 사용)
                        try {
                            publication.artifact(project.getTasks().named("javadocJar"));
                        } catch (org.gradle.api.UnknownTaskException e) {
                            // javadocJar 태스크가 없으면 무시
                        }

                        // POM 설정: api 의존성을 수동으로 추가 (Shaded 모드에서는 components.java를 못 쓰므로)
                        org.gradle.api.artifacts.Configuration apiConfig = project.getConfigurations()
                                .findByName("api");
                        if (apiConfig != null) {
                            publication.pom(pom -> {
                                pom.withXml(xml -> {
                                    // Groovy Node 사용
                                    Object rootObj = xml.asNode();
                                    // groovy.util.Node 캐스팅 (Gradle 내장 Groovy 사용)
                                    if (rootObj instanceof groovy.util.Node) {
                                        groovy.util.Node root = (groovy.util.Node) rootObj;

                                        groovy.util.Node dependenciesNode;
                                        java.util.List<?> depNodes = (java.util.List<?>) root.get("dependencies");
                                        if (depNodes != null && !depNodes.isEmpty()) {
                                            dependenciesNode = (groovy.util.Node) depNodes.get(0);
                                        } else {
                                            dependenciesNode = root.appendNode("dependencies");
                                        }

                                        // 기존 하위 노드 제거 (중복 방지)
                                        dependenciesNode.children().clear();

                                        for (org.gradle.api.artifacts.Dependency dep : apiConfig.getAllDependencies()) {
                                            String g = dep.getGroup();
                                            String a = dep.getName();
                                            String v = dep.getVersion();

                                            // Project Dependency 처리
                                            if (dep instanceof org.gradle.api.artifacts.ProjectDependency) {
                                                try {
                                                    java.lang.reflect.Method getProjectMethod = dep.getClass()
                                                            .getMethod("getDependencyProject");
                                                    org.gradle.api.Project depProject = (org.gradle.api.Project) getProjectMethod
                                                            .invoke(dep);
                                                    g = depProject.getGroup().toString();
                                                    a = depProject.getName();
                                                    v = depProject.getVersion().toString();
                                                } catch (Exception e) {
                                                    // Reflection failed or method not found
                                                    project.getLogger().warn(
                                                            "⚠️ [Shadow Publish] Failed to resolve ProjectDependency via reflection: "
                                                                    + e.getMessage());
                                                }
                                            }

                                            if (g != null && a != null && !"unspecified".equals(a)) {
                                                groovy.util.Node depNode = dependenciesNode.appendNode("dependency");
                                                depNode.appendNode("groupId", g);
                                                depNode.appendNode("artifactId", a);
                                                if (v != null && !v.isEmpty() && !"unspecified".equals(v)) {
                                                    depNode.appendNode("version", v);
                                                }
                                                depNode.appendNode("scope", "compile");
                                            }
                                        }
                                    }
                                });
                            });
                            info(project, "✅ [Shadow 배포] POM 파일에 'api' 의존성을 수동으로 추가했습니다.",
                                    "✅ [Shadow Publish] Manually added 'api' dependencies to generated POM.");
                        }
                    });
        });
    }

    /**
     * Updates the version info and adds a runtime dependency guide in README files matching the given regex patterns or file paths.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 지정된 정규식 패턴(예: {@code "^README(\\..+)?\\.md$"}, {@code "^README\\..*\\.md$"}) 또는 파일 경로 문자열에
     * 매칭되는 모든 README 파일의 버전 정보 및 런타임 의존성 가이드를 업데이트합니다.
     * <p>
     * <b>[파일 경로 해석 및 안전성]</b><br>
     * 단순 파일 경로를 문자열로 전달할 경우, Gradle의 {@code project.file(pattern)}을 통해 해당 서브프로젝트
     * 디렉토리({@code project.getProjectDir()}) 기준으로 절대경로를 안전하게 해결하므로, 스크립트에서
     * {@code file("README.md")}와 같이 감싸지 않고 단순 문자열만 전달해도 정확하게 대상을 찾습니다.
     * </p>
     * <p>
     * <b>[사용 예시 (build.gradle.kts)]</b>
     * </p>
     * <pre>{@code
     * // 1. 인자 없이 호출 (기본 정규식 "^README(\\..+)?\\.md$" 적용 -> README.md 및 README.*.md 자동 처리)
     * S2BuildUtils.updateReadmeWithVersionAndDependencies(project)
     *
     * // 2. 정규식 패턴 직접 지정
     * S2BuildUtils.updateReadmeWithVersionAndDependencies(project, "^README(\\..+)?\\.md$")
     * S2BuildUtils.updateReadmeWithVersionAndDependencies(project, "^README\\.md$", "^README\\..*\\.md$")
     *
     * // 3. 파일명/상대경로 문자열 직접 지정 (file() 감싸기 불필요)
     * S2BuildUtils.updateReadmeWithVersionAndDependencies(project, "README.md", "README.ko.md")
     * }</pre>
     *
     * @param project  The Gradle project instance | Gradle 프로젝트 객체
     * @param patterns Regex patterns or relative file paths | 정규식 패턴 또는 상대 파일 경로 목록 (생략 시 기본 패턴 적용)
     */
    public static void updateReadmeWithVersionAndDependencies(Project project, String... patterns) {
        if (patterns == null || patterns.length == 0) {
            patterns = new String[] { "^README(\\..+)?\\.md$" };
        }

        File projectDir = project.getProjectDir();
        Set<File> targetFiles = new LinkedHashSet<>();

        for (String patternStr : patterns) {
            if (patternStr == null || patternStr.isBlank()) {
                continue;
            }

            // 1. 직접 존재하는 파일 경로인지 확인 (project.file()을 사용하여 서브프로젝트 디렉토리 기준 정확한 해결)
            File directFile = project.file(patternStr);
            if (directFile.exists() && directFile.isFile()) {
                targetFiles.add(directFile);
                continue;
            }

            // 2. 정규식 패턴으로 프로젝트 디렉토리 내 파일 매칭
            try {
                Pattern regex = Pattern.compile(patternStr);
                File[] matchedFiles = projectDir.listFiles((dir, name) -> regex.matcher(name).matches());
                if (matchedFiles != null) {
                    targetFiles.addAll(Arrays.asList(matchedFiles));
                }
            } catch (java.util.regex.PatternSyntaxException e) {
                // 단순 파일명 fallback
                File fallback = new File(projectDir, patternStr);
                if (fallback.exists() && fallback.isFile()) {
                    targetFiles.add(fallback);
                }
            }
        }

        if (!targetFiles.isEmpty()) {
            List<File> sortedFiles = new ArrayList<>(targetFiles);
            sortedFiles.sort((f1, f2) -> {
                if ("README.md".equals(f1.getName()))
                    return -1;
                if ("README.md".equals(f2.getName()))
                    return 1;
                return f1.getName().compareTo(f2.getName());
            });
            for (File f : sortedFiles) {
                updateReadmeWithVersionAndDependencies(project, f);
            }
        }
    }

    /**
     * Updates the version and dependency guide in all README files (README.md, README.*.md) in the project directory.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 프로젝트 디렉토리 내의 모든 README 파일(README.md, README.*.md)의 버전 및 의존성 가이드를 업데이트합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void updateReadmeWithVersionAndDependencies(Project project) {
        updateReadmeWithVersionAndDependencies(project, (String[]) null);
    }

    /**
     * Updates the version info and adds a runtime dependency guide to the target README file if needed.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * README 파일의 버전 정보를 업데이트하고, 필요한 경우 런타임 의존성 가이드를 추가합니다.
     * 파일명이 {@code *.ko.md}인 경우 한국어 가이드 문구를 주입하고, 그 외에는 영문 가이드 문구를 주입합니다.
     * <p>
     * 1. 버전 업데이트: S2 아티팩트 의존성 표기(Gradle·Maven·인라인 코드), 플러그인 {@code id(...) version},
     * {@code <아티팩트> Version: x.y.z (YYYY-MM-DD)} 줄을 현재 버전(및 버전 카탈로그 값)으로 교체합니다.
     * 2. 의존성 가이드: {@code compileOnly}로 선언된 라이브러리가 있다면, 소비자가 런타임에 추가해야 함을 README에 삽입합니다.
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @param file    Target file (usually README.md or README.*.md) | 대상 파일 (주로 README.md 또는 README.*.md)
     */
    public static void updateReadmeWithVersionAndDependencies(Project project, File file) {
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

            // 1-1. 각 아티팩트의 Gradle, Maven 의존성 및 버전 줄 자동 치환
            for (Map.Entry<String, String> entry : artifactVersions.entrySet()) {
                String artifactId = entry.getKey();
                String ver = entry.getValue();
                if (!isValidVersion(ver)) {
                    continue;
                }

                // Gradle 의존성 치환: implementation 'io.github.devers2:s2-core:x.x.x'
                Pattern gradleDepPattern = Pattern.compile(
                        "((?:implementation|api|compileOnly)[ \\t]+['\"](?:io\\.github\\.devers2(?:\\.internal)?):\\Q"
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
                        "(id\\s*[('\"']\\Q" + pluginId + "\\E['\"']\\s*\\)?\\s+version\\s+['\"])[^'\"]+(['\"])");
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

            if (!depLines.isEmpty()) {
                StringBuilder depsBlock = new StringBuilder();
                depsBlock.append("\n").append(stdStartMarker).append("\n\n---\n\n");
                if (isKorean) {
                    depsBlock.append("**특정 기능(예: S2BindValidator)을 사용하려면 런타임에 다음 의존성을 엔드유저 프로젝트에 명시적으로 추가해야 합니다.** ");
                    depsBlock.append("이 의존성이 누락되면 런타임에 `java.lang.NoClassDefFoundError`가 발생합니다.\n\n");
                    depsBlock.append("**[Gradle 사용자]**\n\n```groovy\ndependencies {\n");
                    depsBlock.append("    // 선택적 기능을 위한 필수 런타임 의존성\n");
                } else {
                    depsBlock.append(
                            "**To use certain functionalities (e.g., S2BindValidator), the end-user project must explicitly add the following dependencies to be available at runtime.** ");
                    depsBlock.append(
                            "Failure to include these dependencies will result in a `java.lang.NoClassDefFoundError` at runtime.\n\n");
                    depsBlock.append("**[For Gradle Users]**\n\n```groovy\ndependencies {\n");
                    depsBlock.append("    // Essential runtime dependencies for optional functionalities\n");
                }
                for (String dl : depLines)
                    depsBlock.append(dl).append("\n");
                depsBlock.append("}\n```\n\n").append(stdEndMarker);

                // 4. 기존 블록 교체 또는 추가 로직임
                Pattern fullBlockPattern = Pattern.compile("\n?" + startMarkerPattern + ".*?" + endMarkerPattern,
                        Pattern.DOTALL);
                if (fullBlockPattern.matcher(content).find()) {
                    // 기존에 어떤 형태의 마커가 있든 새 블록으로 교체함 (중복 방지 핵심)
                    content = fullBlockPattern.matcher(content).replaceAll(depsBlock.toString());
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

    /**
     * Updates a specific version key in gradle/libs.versions.toml with the given version.
     * <p>
     * The TOML file location is resolved automatically by searching standard Gradle convention paths
     * (rootDir, projectDir, and ancestor directories for composite builds).
     * </p>
     * <p>
     * <b>[한국어 설명]</b><br>
     * {@code gradle/libs.versions.toml} 파일의 [versions] 섹션에서 지정된 {@code versionKey}의 버전을
     * {@code newVersion}으로 자동 동기화합니다. TOML 파일 경로는 Gradle 표준 규약에 따라 자동 탐색됩니다.
     * </p>
     *
     * @param project    The Gradle project instance | Gradle 프로젝트 객체
     * @param versionKey Version key in [versions] (e.g. "s2-validator-plugin") | [versions] 섹션 내 버전 키
     * @param newVersion New version string | 갱신할 새 버전 문자열
     * @see #syncVersionToCatalog(Project, Object, String, String)
     */
    public static void syncVersionToCatalog(Project project, String versionKey, String newVersion) {
        syncVersionToCatalog(project, (File) null, versionKey, newVersion);
    }

    /**
     * Updates a specific version key in a Version Catalog TOML file with the given version,
     * using an explicitly provided TOML file location.
     * <p>
     * This overload is useful when:
     * <ul>
     *   <li>The TOML file uses a non-standard name or location (e.g. {@code gradle/dependencies.toml})</li>
     *   <li>Multiple version catalogs exist in the project</li>
     *   <li>The TOML file resides outside the standard ancestor-directory search scope</li>
     *   <li>Explicit path control is required for testing or CI scenarios</li>
     * </ul>
     * When {@code customTomlPath} is {@code null}, the method falls back to the automatic
     * convention-based lookup (same as {@link #syncVersionToCatalog(Project, String, String)}).
     * <p>
     * <b>[한국어 설명]</b><br>
     * 사용자가 직접 지정한 {@code customTomlPath} 경로의 TOML 파일에서 {@code versionKey}의 버전을
     * {@code newVersion}으로 동기화합니다. {@code File}, {@code java.nio.file.Path}, {@code String} 타입을
     * 모두 지원합니다. {@code null}을 전달하면 자동 탐색 방식(표준 규약 경로)으로 폴백됩니다.
     * </p>
     *
     * @param project        The Gradle project instance | Gradle 프로젝트 객체
     * @param customTomlPath Custom TOML file location: accepts {@link File}, {@link java.nio.file.Path},
     *                       or {@link String}. Pass {@code null} to use automatic convention-based lookup.
     *                       | 커스텀 TOML 파일 경로 ({@code File}, {@code Path}, {@code String} 허용).
     *                       {@code null} 전달 시 자동 탐색으로 폴백.
     * @param versionKey     Version key in [versions] section (e.g. "s2-validator-plugin")
     *                       | [versions] 섹션 내 버전 키
     * @param newVersion     New version string | 갱신할 새 버전 문자열
     */
    public static void syncVersionToCatalog(Project project, Object customTomlPath, String versionKey, String newVersion) {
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

    /**
     * Toggles specific sections in the NOTICE file based on active features.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@code activeFeatures}에 따라 NOTICE 파일 내의 특정 섹션을 활성화/비활성화하여 임시 파일로 반환합니다.
     * 원본 파일은 유지되며, {@code build/tmp} 디렉토리에 새로운 파일이 생성됩니다.
     *
     * @param project    The Gradle project instance | Gradle 프로젝트 객체
     * @param sourceFile Original NOTICE file | 원본 NOTICE 파일
     * @return Temporary NOTICE file with modified content | 수정된 내용을 담은 임시 NOTICE 파일
     */
    public static File updateNoticeFileWithActiveFeatures(Project project, File sourceFile) {
        if (!sourceFile.exists())
            return sourceFile;

        try {
            String content = new String(Files.readAllBytes(sourceFile.toPath()), StandardCharsets.UTF_8);
            Object activeFeaturesObj = setting(project, "activeFeatures");

            Set<String> activeFeatures = new HashSet<>();
            if (activeFeaturesObj instanceof Collection) {
                for (Object f : (Collection<?>) activeFeaturesObj) {
                    if (f != null)
                        activeFeatures.add(String.valueOf(f).trim());
                }
            }

            // 마커 패턴: [//]: # 'SECTION_START:Key' ... [//]: # 'SECTION_END:Key'
            Pattern sectionPattern = Pattern.compile(
                    "\\[//\\]: # [\\'\\\"\\(]SECTION_START:(.*?)[\\'\\\"\\)](.*?)\\[//\\]: # [\\'\\\"\\(]SECTION_END:\\1[\\'\\\"\\)]",
                    Pattern.DOTALL);
            Matcher matcher = sectionPattern.matcher(content);
            StringBuilder sb = new StringBuilder();
            int lastEnd = 0;

            while (matcher.find()) {
                sb.append(content, lastEnd, matcher.start());
                String featureKey = matcher.group(1);
                String sectionContent = matcher.group(2);

                if (activeFeatures.contains(featureKey)) {
                    // 기능이 활성화된 경우 내용 유지 (마커는 제거하여 깨끗한 NOTICE 파일 생성)
                    sb.append(sectionContent.trim()).append("\n");
                } else {
                    // 기능이 비활성화된 경우 내용 제거
                }
                lastEnd = matcher.end();
            }
            sb.append(content.substring(lastEnd));

            String newContent = sb.toString();
            // 연속된 줄바꿈 정리 (최대 2개까지만 허용)
            newContent = newContent.replaceAll("(\\r?\\n){3,}", "\n\n");

            // 임시 출력 파일 설정
            File tempOutputDir = project.getLayout().getBuildDirectory().dir("tmp/licenses").get().getAsFile();
            if (!tempOutputDir.exists()) {
                tempOutputDir.mkdirs();
            }
            File tempNoticeFile = new File(tempOutputDir, "NOTICE");

            Files.write(tempNoticeFile.toPath(), newContent.getBytes(StandardCharsets.UTF_8));
            return tempNoticeFile;

        } catch (IOException e) {
            warn(project, "⚠️ [라이선스] 동적 NOTICE 파일 생성 실패: " + e.getMessage(),
                    "⚠️ [License] Failed to generate dynamic NOTICE file: " + e.getMessage());
            return sourceFile;
        }
    }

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

                String notation = (g != null && v != null) ? g + ":" + n + ":" + v : (g != null ? g + ":" + n : n);
                String line = "    implementation '" + notation + "'";
                if (!depLines.contains(line))
                    depLines.add(line);
            }
        }
        return depLines;
    }

    /**
     * Returns a set of transitive dependency IDs for local project dependencies.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 로컬 프로젝트 의존성의 전이 의존성(Children) ID 집합을 반환합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @return Set of dependency IDs to exclude ("group:name") | 제외할 의존성 ID 집합 ("group:name")
     */
    private static Set<String> getTransitiveDependenciesOfLocalProjects(Project project) {
        Set<String> dependenciesToExclude = new java.util.HashSet<>();

        org.gradle.api.artifacts.Configuration runtimeConfig = project.getConfigurations()
                .findByName("runtimeClasspath");
        if (runtimeConfig == null)
            return dependenciesToExclude;

        try {
            org.gradle.api.artifacts.ResolvedConfiguration resolvedConfig = runtimeConfig.getResolvedConfiguration();
            for (org.gradle.api.artifacts.ResolvedDependency dep : resolvedConfig.getFirstLevelModuleDependencies()) {
                boolean isProject = false;
                for (org.gradle.api.artifacts.ResolvedArtifact artifact : dep.getModuleArtifacts()) {
                    if (artifact.getId()
                            .getComponentIdentifier() instanceof org.gradle.api.artifacts.component.ProjectComponentIdentifier) {
                        isProject = true;
                        break;
                    }
                }

                if (isProject) {
                    for (org.gradle.api.artifacts.ResolvedDependency transitive : dep.getChildren()) {
                        dependenciesToExclude.add(transitive.getModuleGroup() + ":" + transitive.getModuleName());
                    }
                }
            }
        } catch (Exception e) {
            warn(project, "⚠️ [의존성] 제외 대상 계산 중 의존성 해제 실패: " + e.getMessage(),
                    "⚠️ [S2BuildUtils] Failed to resolve dependencies for exclusion calculation: " + e.getMessage());
        }
        return dependenciesToExclude;
    }

    /**
     * Excludes transitive dependencies of local project dependencies from the Shadow JAR.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 로컬 프로젝트 의존성({@code ProjectDependency})의 전이 의존성을 Shadow JAR에서 제외합니다.
     *
     * @param project   The Gradle project instance | Gradle 프로젝트 객체
     * @param shadowJar Shadow JAR task | Shadow JAR 태스크
     */
    private static void excludeTransitiveDependenciesOfLocalProjects(Project project,
            com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar shadowJar) {
        Set<String> dependenciesToExclude = getTransitiveDependenciesOfLocalProjects(project);
        if (!dependenciesToExclude.isEmpty()) {
            shadowJar.dependencies(dependenciesSpec -> {
                dependenciesToExclude.forEach(depId -> {
                    dependenciesSpec.exclude(dependenciesSpec.dependency(depId));
                });
            });
            info(project, "      🚫 [Shadow] 중복된 전이 의존성 " + dependenciesToExclude.size() + "개를 제외했습니다.",
                    "      🚫 [Shadow] Excluded " + dependenciesToExclude.size()
                            + " duplicated transitive dependencies.");
            dependenciesToExclude.forEach(depId -> project.getLogger().debug("         - Exclude: " + depId));
        }
    }

    /**
     * Relocates the packages of the relocatable dependencies under {@code prefix}, excluding the packages of
     * {@code api} dependencies that fall under the same prefix (for example {@code org.apache} of an implementation
     * dependency and {@code org.apache.commons.lang3} of an api dependency).
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 재배치 대상 의존성의 패키지를 {@code prefix} 아래로 옮기되, 같은 접두어 아래에 있는 {@code api} 의존성 패키지는 제외합니다
     * (예: implementation 의존성의 {@code org.apache} 와 api 의존성의 {@code org.apache.commons.lang3}). 제외하지 않으면 공개 API 에
     * 드러나는 api 클래스의 참조까지 바뀌어 사용하는 쪽에서 클래스를 찾지 못합니다.
     *
     * @param project   The Gradle project instance | Gradle 프로젝트 객체
     * @param shadowJar Shadow JAR task | Shadow JAR 태스크
     * @param prefix    Relocation package prefix | 재배치 패키지 접두어
     */
    private static void applyRelocations(Project project,
            com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar shadowJar, String prefix) {
        Set<String> apiPackages = extractApiPackages(project);
        for (String pkg : extractPackagesToRelocate(project)) {
            String toPackage = prefix + "." + pkg;
            List<String> excludes = apiPackages.stream()
                    .filter(apiPkg -> apiPkg.equals(pkg) || apiPkg.startsWith(pkg + "."))
                    .sorted()
                    .map(apiPkg -> apiPkg + ".*")
                    .toList();
            // 한 단계짜리 패키지(예: org)는 그 패키지에 바로 있는 클래스만 옮긴다
            // (하위 패키지까지 옮기면 org.w3c·org.xml 같은 JDK 패키지 참조까지 바뀌어 실행 중에 깨짐)
            boolean singleSegment = pkg.indexOf('.') < 0;
            shadowJar.relocate(pkg, toPackage, relocator -> {
                if (singleSegment) {
                    relocator.include(pkg + ".*");
                }
                excludes.forEach(relocator::exclude);
            });
            info(project, "✅ [Shadow] 패키지 재배치: " + pkg + " -> " + toPackage,
                    "✅ [Shadow] Relocate Package: " + pkg + " -> " + toPackage);
            if (!excludes.isEmpty()) {
                info(project, "   ↳ api 패키지 제외: " + excludes, "   ↳ Excluding api packages: " + excludes);
            }
        }
    }

    /**
     * Returns every package (not just the top level) contained in the {@code api} dependency JARs.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@code api} 의존성 JAR 에 들어 있는 모든 패키지(최상위만이 아닌 전체 이름)를 반환합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @return Set of api package names | api 패키지 이름 집합
     */
    private static Set<String> extractApiPackages(Project project) {
        Set<String> packages = new java.util.HashSet<>();
        Set<String> apiIds = getApiArtifactIDs(project);
        org.gradle.api.artifacts.Configuration runtimeConfig = project.getConfigurations()
                .findByName("runtimeClasspath");
        if (apiIds.isEmpty() || runtimeConfig == null || !runtimeConfig.isCanBeResolved()) {
            return packages;
        }
        try {
            for (ResolvedArtifact artifact : runtimeConfig.getResolvedConfiguration().getResolvedArtifacts()) {
                String id = artifact.getModuleVersion().getId().getGroup() + ":"
                        + artifact.getModuleVersion().getId().getName();
                File file = artifact.getFile();
                if (apiIds.contains(id) && file != null && file.getName().toLowerCase().endsWith(".jar")) {
                    scanJarForPackages(project, file, packages, false);
                }
            }
        } catch (Exception e) {
            warn(project, "⚠️ [Shadow] api 패키지 스캔 중 오류: " + e.getMessage(),
                    "⚠️ [Shadow] Error while scanning api packages: " + e.getMessage());
        }
        return packages;
    }

    /**
     * Extracts the list of packages to relocate.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 패키지 재배치(Relocation) 대상 목록을 추출합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @return Set of package names to relocate | 재배치 대상 패키지 집합
     */
    private static Set<String> extractPackagesToRelocate(Project project) {
        Set<String> packagesToRelocate = new java.util.HashSet<>();
        Set<String> targetArtifactIds = getRelocatableArtifactIDs(project);

        info(project, "🔍 [Shadow] 패키지 재배치 대상 스캔을 시작합니다...",
                "🔍 [Shadow] Starting scan for relocation target packages...");

        org.gradle.api.artifacts.Configuration runtimeConfig = project.getConfigurations()
                .findByName("runtimeClasspath");
        if (runtimeConfig != null && runtimeConfig.isCanBeResolved()) {
            try {
                Set<ResolvedArtifact> artifacts = runtimeConfig.getResolvedConfiguration().getResolvedArtifacts();
                for (ResolvedArtifact artifact : artifacts) {
                    String id = artifact.getModuleVersion().getId().getGroup() + ":"
                            + artifact.getModuleVersion().getId().getName();

                    // 대상 아티팩트만 스캔
                    if (!targetArtifactIds.contains(id))
                        continue;

                    File file = artifact.getFile();
                    if (file == null || !file.exists() || !file.getName().toLowerCase().endsWith(".jar"))
                        continue;

                    info(project, "📦 [Shadow] JAR 스캔 중: " + file.getName() + " (" + id + ")",
                            "📦 [Shadow] Scanning JAR: " + file.getName() + " (" + id + ")");
                    scanJarForPackages(project, file, packagesToRelocate, true);
                }
            } catch (Exception ignored) {
            }
        }
        return packagesToRelocate;
    }

    /**
     * Returns a set of artifact IDs (Group:Name) that are targets for relocation.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 패키지 재배치 대상이 되는 아티팩트 ID(Group:Name) 목록을 추출합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @return Set of relocatable artifact IDs | 재배치 대상 아티팩트 ID 집합
     */
    private static Set<String> getRelocatableArtifactIDs(Project project) {
        Set<String> relocatableIds = new java.util.HashSet<>();
        Set<String> apiDependencyIds = getApiArtifactIDs(project);

        org.gradle.api.artifacts.Configuration runtimeConfig = project.getConfigurations()
                .findByName("runtimeClasspath");
        if (runtimeConfig != null && runtimeConfig.isCanBeResolved()) {
            try {
                Set<ResolvedArtifact> artifacts = runtimeConfig.getResolvedConfiguration().getResolvedArtifacts();
                for (ResolvedArtifact artifact : artifacts) {
                    String id = artifact.getModuleVersion().getId().getGroup() + ":"
                            + artifact.getModuleVersion().getId().getName();
                    if (apiDependencyIds.contains(id))
                        continue;
                    if (artifact.getId()
                            .getComponentIdentifier() instanceof org.gradle.api.artifacts.component.ProjectComponentIdentifier)
                        continue;
                    relocatableIds.add(id);
                }
            } catch (Exception e) {
                warn(project, "⚠️ [Shadow] runtimeClasspath 분석 중 오류: " + e.getMessage(),
                        "⚠️ [Shadow] Error during runtimeClasspath analysis: " + e.getMessage());
            }
        }
        return relocatableIds;
    }

    /**
     * Returns the IDs (Group:Name) of the {@code api} dependencies, transitive ones included.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@code api} 의존성(전이 포함)의 아티팩트 ID(Group:Name) 집합을 반환합니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @return Set of api artifact IDs | api 아티팩트 ID 집합
     */
    private static Set<String> getApiArtifactIDs(Project project) {
        Set<String> apiDependencyIds = new java.util.HashSet<>();
        try {
            org.gradle.api.artifacts.Configuration apiConfig = project.getConfigurations().findByName("api");
            if (apiConfig != null) {
                org.gradle.api.artifacts.Configuration resolvableApi = project.getConfigurations()
                        .detachedConfiguration();
                resolvableApi.getDependencies().addAll(apiConfig.getAllDependencies());
                resolvableApi.attributes(attrs -> {
                    attrs.attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE, project.getObjects().named(
                            org.gradle.api.attributes.Usage.class, org.gradle.api.attributes.Usage.JAVA_RUNTIME));
                });
                resolvableApi.setTransitive(true);
                Set<ResolvedArtifact> apiArtifacts = resolvableApi.getResolvedConfiguration().getResolvedArtifacts();
                for (ResolvedArtifact artifact : apiArtifacts) {
                    apiDependencyIds.add(artifact.getModuleVersion().getId().getGroup() + ":"
                            + artifact.getModuleVersion().getId().getName());
                }
            }
        } catch (Exception e) {
            org.gradle.api.artifacts.Configuration apiConfig = project.getConfigurations().findByName("api");
            if (apiConfig != null) {
                for (org.gradle.api.artifacts.Dependency dep : apiConfig.getAllDependencies()) {
                    if (dep.getGroup() != null && dep.getName() != null) {
                        apiDependencyIds.add(dep.getGroup() + ":" + dep.getName());
                    }
                }
            }
        }
        return apiDependencyIds;
    }

    /**
     * Scans a JAR file and extracts its package names: the top-level ones, or every full name.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * JAR 파일을 스캔하여 패키지명을 추출합니다: 최상위 패키지명, 또는 전체 패키지명.
     *
     * @param project  The Gradle project instance | Gradle 프로젝트 객체
     * @param jarFile  The JAR file to scan | 스캔할 JAR 파일
     * @param packages Set to store extracted packages | 추출된 패키지를 저장할 집합
     * @param topLevel {@code true} for top-level packages only | 최상위 패키지만 담으면 {@code true}
     */
    private static void scanJarForPackages(Project project, File jarFile, Set<String> packages, boolean topLevel) {
        try (JarFile jar = new JarFile(jarFile)) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || name.startsWith("META-INF") || !name.endsWith(".class"))
                    continue;
                int lastSlash = name.lastIndexOf('/');
                if (lastSlash > 0) {
                    String path = name.substring(0, lastSlash);
                    String packageName = path.replace('/', '.');
                    String candidate = topLevel ? getTopLevelPackage(packageName) : packageName;
                    if (isValidPackage(candidate))
                        packages.add(candidate);
                }
            }
        } catch (IOException e) {
            warn(project, "⚠️ [Shadow] JAR 스캔 실패 (" + jarFile.getName() + "): " + e.getMessage(),
                    "⚠️ [Shadow] JAR scan failed (" + jarFile.getName() + "): " + e.getMessage());
        }
    }

    private static String getTopLevelPackage(String packageName) {
        String[] parts = packageName.split("\\.");
        if (parts.length >= 2)
            return parts[0] + "." + parts[1];
        return packageName;
    }

    private static boolean isValidPackage(String pkg) {
        return !pkg.startsWith("java.") && !pkg.startsWith("javax.") && !pkg.startsWith("sun.")
                && !pkg.startsWith("jdk.") &&
                !pkg.startsWith("io.github.devers2.") && !pkg.startsWith("org.w3c.") && !pkg.startsWith("org.xml.");
    }

    // ========================================================================
    // Central Portal Publishing (Hijack Task)
    // ========================================================================

    /**
     * Copies the files of one publication into {@code bundleDir} under their Maven names, with signatures and MD5/SHA-1
     * checksums: every registered artifact ({@code artifactId-version[-classifier].ext}) and the POM. Only what the
     * publication declares is taken, so other files in {@code build/libs} never slip in.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Publication 하나의 파일을 Maven 이름으로 {@code bundleDir}에 복사하고 서명과 MD5/SHA-1 체크섬을 함께 둡니다: 등록된 모든
     * 아티팩트({@code artifactId-version[-classifier].ext})와 POM. Publication 이 선언한 것만 담으므로 {@code build/libs}의 다른 파일이
     * 섞이지 않습니다.
     *
     * @param publication The publication | Publication
     * @param buildDir    The project build directory | 프로젝트 build 폴더
     * @param bundleDir   Where the bundle files go | 번들 파일을 둘 폴더
     * @return The files to put in the Zip bundle | Zip 번들에 넣을 파일
     * @throws IOException when an artifact, the POM or a signature is missing, or copying fails | 아티팩트·POM·서명이 없거나 복사 실패 시
     */
    static List<File> centralBundleFiles(MavenPublication publication, File buildDir, File bundleDir) throws IOException {
        String base = publication.getArtifactId() + "-" + publication.getVersion();
        List<File> files = new ArrayList<>();
        List<String> missing = new ArrayList<>();

        for (org.gradle.api.publish.maven.MavenArtifact artifact : publication.getArtifacts()) {
            String classifier = artifact.getClassifier();
            String name = base + (classifier == null || classifier.isBlank() ? "" : "-" + classifier) + "."
                    + artifact.getExtension();
            bundleWithSignature(artifact.getFile(), name, bundleDir, files, missing);
        }
        File pomDir = new File(buildDir, "publications/" + publication.getName());
        bundleWithSignature(new File(pomDir, "pom-default.xml"), base + ".pom", bundleDir, files, missing);

        if (!missing.isEmpty()) {
            throw new IOException((isKorean() ? "파일 또는 서명(.asc)이 없습니다 (Maven Central 은 모든 파일에 서명이 필요): "
                    : "Missing files or signatures (.asc); Maven Central requires every file to be signed: ") + missing);
        }

        List<File> checksums = new ArrayList<>();
        for (File file : files) {
            if (file.getName().endsWith(".asc")) {
                continue;
            }
            byte[] content = Files.readAllBytes(file.toPath());
            for (String[] algorithm : new String[][] { { "MD5", "md5", "%032x" }, { "SHA-1", "sha1", "%040x" } }) {
                try {
                    String hash = String.format(algorithm[2], new java.math.BigInteger(1,
                            java.security.MessageDigest.getInstance(algorithm[0]).digest(content)));
                    File checksum = new File(bundleDir, file.getName() + "." + algorithm[1]);
                    Files.write(checksum.toPath(), hash.getBytes(StandardCharsets.UTF_8));
                    checksums.add(checksum);
                } catch (java.security.NoSuchAlgorithmException e) {
                    throw new IOException(e);
                }
            }
        }
        files.addAll(checksums);
        return files;
    }

    /** Copies a file and its {@code .asc} signature under {@code name}; records what is missing | 파일과 서명을 복사, 없는 것은 기록 */
    private static void bundleWithSignature(File file, String name, File bundleDir, List<File> files, List<String> missing)
            throws IOException {
        File signature = new File(file.getPath() + ".asc");
        if (!file.isFile()) {
            missing.add(name);
            return;
        }
        if (!signature.isFile()) {
            missing.add(name + ".asc");
            return;
        }
        File target = new File(bundleDir, name);
        File targetSignature = new File(bundleDir, name + ".asc");
        Files.copy(file.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(signature.toPath(), targetSignature.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        files.add(target);
        files.add(targetSignature);
    }

    /**
     * Detects Central Portal publishing task and replaces it with Zip bundle upload.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Central Portal 배포 태스크를 감지하여 Zip 번들 업로드 방식으로 교체합니다.
     * <p>
     * Maven Central Portal의 새로운 API는 Zip 번들 업로드를 필수로 요구합니다.
     * 모든 아티팩트와 서명을 포함한 Zip 번들을 생성하여 업로드합니다.
     * </p>
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    public static void configureCentralPortalPublishing(Project project) {
        project.afterEvaluate(p -> {
            p.getTasks().withType(org.gradle.api.publish.maven.tasks.PublishToMavenRepository.class)
                    .configureEach(task -> {
                        // CentralPortal 리포지토리로 배포하는 태스크인지 확인
                        if (task.getRepository() != null && "CentralPortal".equals(task.getRepository().getName())) {
                            // 1. Repository URL (build.gradle 설정 값 사용)
                            final String centralUploadUrl = task.getRepository().getUrl().toString();

                            // 2. 기존 동작 제거 및 새 동작 주입
                            task.getActions().clear();

                            // 서명 태스크 의존성 강제 추가
                            // - Gradle 플러그인 프로젝트에서는 여러 Publication(sign tasks)이 존재할 수 있으므로
                            // 모든 Sign 타입 태스크에 대해 의존성을 추가하여 .asc 파일이 항상 생성되도록 보장한다.
                            task.dependsOn(p.getTasks().withType(org.gradle.plugins.signing.Sign.class));
                            info(project, "🔗 [중앙 포털] 서명 태스크 의존성 설정 완료",
                                    "🔗 [Central Portal] Set dependency on signing tasks.");

                            task.doLast(t -> {
                                // Publication 정보 직접 가져오기 (각 Publication마다 다른 artifactId 사용)
                                org.gradle.api.publish.maven.MavenPublication publication = (org.gradle.api.publish.maven.MavenPublication) task
                                        .getPublication();
                                String publicationName = publication.getName();

                                String groupId = publication.getGroupId();
                                String artifactId = publication.getArtifactId();
                                String version = publication.getVersion();

                                info(
                                        project,
                                        "🚀 [중앙 포털] Zip 번들 업로드를 시작합니다 [" + publicationName + "] - artifactId: "
                                                + artifactId,
                                        "🚀 [Central Portal] Starting Zip bundle upload [" + publicationName
                                                + "] - artifactId: " + artifactId);

                                File buildDir = project.getLayout().getBuildDirectory().getAsFile().get();

                                // Publication별 독립적인 번들 디렉토리
                                File bundleDir = new File(buildDir, "distributions/central-bundle/" + publicationName);
                                if (bundleDir.exists())
                                    project.delete(bundleDir);
                                bundleDir.mkdirs();

                                // 등록된 아티팩트·POM 과 서명, 체크섬 (서명이 하나라도 없으면 실패)
                                // | Registered artifacts and POM with signatures and checksums; fails on any missing signature
                                List<File> filesToBundle;
                                try {
                                    filesToBundle = centralBundleFiles(publication, buildDir, bundleDir);
                                } catch (IOException e) {
                                    throw new org.gradle.api.GradleException(isKorean()
                                            ? "❌ [중앙 포털] 번들 파일 준비 실패: " + e.getMessage()
                                            : "❌ [Central Portal] Failed to prepare bundle files: " + e.getMessage(), e);
                                }

                                // 3. Zip 번들 생성 (Maven Layout 적용)
                                // publicationName이 기본 'mavenJava'가 아닐 경우 이름에 publicationName을 추가하여
                                // pluginMaven 등 여러 출판물이 동일한 artifactId/버전으로 덮어쓰지 않도록 방지
                                String bundleFileName = artifactId + "-" + version
                                        + ("mavenJava".equals(publicationName) ? "" : "-" + publicationName) + ".zip";
                                File zipFile = new File(buildDir, "distributions/" + bundleFileName);
                                zipFile.getParentFile().mkdirs();

                                try (FileOutputStream fos = new FileOutputStream(zipFile);
                                        ZipOutputStream zos = new ZipOutputStream(fos)) {

                                    info(project, "📦 [중앙 포털] 번들링 대상 파일 목록 (Maven Layout 적용):",
                                            "📦 [Central Portal] Files for bundling (Maven Layout):");
                                    // Publication의 groupId 사용
                                    String groupPath = groupId.replace(".", "/");
                                    String mavenPathPrefix = groupPath + "/" + artifactId + "/" + version + "/";

                                    for (File file : filesToBundle) {
                                        String entryName = mavenPathPrefix + file.getName();
                                        info(project, "   - " + entryName + " (" + file.length() + " bytes)",
                                                "   - " + entryName + " (" + file.length() + " bytes)");

                                        try {
                                            ZipEntry zipEntry = new ZipEntry(entryName);
                                            zos.putNextEntry(zipEntry);
                                            Files.copy(file.toPath(), zos);
                                            zos.closeEntry();
                                        } catch (Exception e) {
                                            throw new IOException(
                                                    "파일 번들링 중 오류 발생: " + file.getName() + " - " + e.getMessage(), e);
                                        }
                                    }
                                    info(project, "📦 [중앙 포털] Zip 번들 생성 완료: " + zipFile.getAbsolutePath(),
                                            "📦 [Central Portal] Zip bundle created: " + zipFile.getAbsolutePath());
                                    info(project, "   - 포함된 파일 수: " + filesToBundle.size(),
                                            "   - Included files count: " + filesToBundle.size());
                                } catch (IOException e) {
                                    // 상세 에러 메시지를 포함하여 예외 발생
                                    error(project, "❌ [중앙 포털] Zip 생성 중 치명적 오류: " + e.getMessage(),
                                            "❌ [Central Portal] Critical error during Zip creation: " + e.getMessage());
                                    throw new org.gradle.api.GradleException(isKorean()
                                            ? "❌ [중앙 포털] Zip 번들 생성 실패: " + e.getMessage()
                                            : "❌ [Central Portal] Zip bundle creation failed: " + e.getMessage(), e);
                                }

                                // 4. 업로드 (HttpClient)
                                String username = java.util.Objects.toString(project.findProperty("centralUsername"), null);
                                String password = java.util.Objects.toString(project.findProperty("centralPassword"), null);

                                if (username == null || password == null || username.isBlank() || password.isBlank()) {
                                    // A publish task that uploads nothing must not look successful | 업로드하지 않은 배포가 성공으로 보이지 않게 실패시킴
                                    throw new org.gradle.api.GradleException(isKorean()
                                            ? "❌ [중앙 포털] 인증 정보(centralUsername, centralPassword)가 없어 업로드하지 못했습니다. Zip 번들은 만들어졌습니다: "
                                                    + zipFile.getAbsolutePath()
                                            : "❌ [Central Portal] No credentials (centralUsername, centralPassword); nothing was uploaded. The Zip bundle was created: "
                                                    + zipFile.getAbsolutePath());
                                }

                                // 공백 및 따옴표 제거 (사용자 실수 방지)
                                username = username.trim().replace("\"", "").replace("'", "");
                                password = password.trim().replace("\"", "").replace("'", "");

                                info(project, "📤 [중앙 포털] 업로드를 시작합니다...", "📤 [Central Portal] Starting upload...");
                                info(project, "   - User: " + username, "   - User: " + username);
                                project.getLogger().debug("   - Password Length: " + password.length()); // 디버그용 (값은 노출하지 않음)

                                try {
                                    String boundary = "---ContentBoundary" + System.currentTimeMillis();

                                    try (java.io.ByteArrayOutputStream bodyOs = new java.io.ByteArrayOutputStream()) {
                                        bodyOs.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
                                        // Content-Disposition에 실제 파일명 반영
                                        bodyOs.write(("Content-Disposition: form-data; name=\"bundle\"; filename=\""
                                                + bundleFileName + "\"\r\n").getBytes(StandardCharsets.UTF_8));
                                        bodyOs.write(("Content-Type: application/zip\r\n\r\n")
                                                .getBytes(StandardCharsets.UTF_8));
                                        bodyOs.write(Files.readAllBytes(zipFile.toPath()));
                                        bodyOs.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

                                        byte[] bodyBytes = bodyOs.toByteArray();

                                        // 연결 시간 제한은 build.gradle.kts 인라인 구현과 같게 (없으면 응답 없는 서버에서 무한 대기)
                                        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                                                .connectTimeout(java.time.Duration.ofSeconds(60))
                                                .build();

                                        String auth = Base64.getEncoder().encodeToString(
                                                (username + ":" + password).getBytes(StandardCharsets.UTF_8));

                                        HttpRequest request = HttpRequest.newBuilder()
                                                .uri(URI.create(centralUploadUrl))
                                                .header("Authorization", "Basic " + auth)
                                                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                                                .POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes))
                                                .build();

                                        HttpResponse<String> response = client.send(request,
                                                HttpResponse.BodyHandlers.ofString());

                                        if (response.statusCode() >= 200 && response.statusCode() < 300) {
                                            info(project, "✅ [중앙 포털] 업로드 성공! (Deployment ID: " + response.body() + ")",
                                                    "✅ [Central Portal] Upload successful! (Deployment ID: "
                                                            + response.body() + ")");
                                        } else {
                                            if (response.statusCode() == 401) {
                                                String msgKo = "🚨 [중앙 포털] 인증 실패 (401 Unauthorized)\n" +
                                                        "   👉 Sonatype Central Portal은 로그인 비밀번호가 아닌 'User Token'을 사용해야 합니다.\n"
                                                        +
                                                        "   👉 토큰 생성: https://central.sonatype.com/account -> 'Generate User Token'\n"
                                                        +
                                                        "   👉 gradle.properties에 'User Token Name'을 centralUsername으로,\n"
                                                        +
                                                        "      'User Token Password'를 centralPassword로 설정하세요.";
                                                String msgEn = "🚨 [Central Portal] Authentication failed (401 Unauthorized)\n"
                                                        +
                                                        "   👉 Central Portal requires 'User Token', not login password.\n"
                                                        +
                                                        "   👉 Generate Token: https://central.sonatype.com/account -> 'Generate User Token'\n"
                                                        +
                                                        "   👉 Set 'User Token Name' as centralUsername and 'User Token Password' as centralPassword in gradle.properties.";

                                                if (isKorean()) {
                                                    project.getLogger().error(msgKo);
                                                } else {
                                                    project.getLogger().error(msgEn);
                                                }
                                            }
                                            throw new org.gradle.api.GradleException(isKorean()
                                                    ? "❌ [중앙 포털] 업로드 실패 (HTTP " + response.statusCode() + "): "
                                                            + response.body()
                                                    : "❌ [Central Portal] Upload failed (HTTP " + response.statusCode()
                                                            + "): " + response.body());
                                        }
                                    }
                                } catch (Exception e) {
                                    error(project, "❌ [중앙 포털] 업로드 중 예외 발생: " + e.getMessage(),
                                            "❌ [Central Portal] Exception during upload: " + e.getMessage());
                                    throw new org.gradle.api.GradleException(
                                            isKorean() ? "❌ [중앙 포털] 업로드 중 예외 발생: " + e.getMessage()
                                                    : "❌ [Central Portal] Exception during upload: " + e.getMessage(),
                                            e);
                                }
                            });
                        }
                    });
        });
    }
}
