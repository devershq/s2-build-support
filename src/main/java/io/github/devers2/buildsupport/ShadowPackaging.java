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

import static io.github.devers2.buildsupport.S2BuildUtils.ANSI_CYAN;
import static io.github.devers2.buildsupport.S2BuildUtils.ANSI_RESET;
import static io.github.devers2.buildsupport.S2BuildUtils.applyManifest;
import static io.github.devers2.buildsupport.S2BuildUtils.determineSourceJarStatus;
import static io.github.devers2.buildsupport.S2BuildUtils.includeExtraFiles;
import static io.github.devers2.buildsupport.S2BuildUtils.info;
import static io.github.devers2.buildsupport.S2BuildUtils.isKorean;
import static io.github.devers2.buildsupport.S2BuildUtils.setting;
import static io.github.devers2.buildsupport.S2BuildUtils.shadedPackagePrefix;
import static io.github.devers2.buildsupport.S2BuildUtils.warn;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import org.gradle.api.Project;
import org.gradle.api.artifacts.Dependency;
import org.gradle.api.artifacts.ResolvedArtifact;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.file.DuplicatesStrategy;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.javadoc.Javadoc;

/**
 * Shadow mode: the relocated JAR, its POM and the {@code testArtifact} task.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * Shadow 모드 구현입니다: 재배치한 JAR, 그 POM, {@code testArtifact} 태스크.
 */
final class ShadowPackaging {

    private ShadowPackaging() {}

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
    static boolean notifyShadowPluginStatus(Project project) {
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
     * @param publishing         Whether this build publishes | 배포 여부
     * @param archiveBaseName    Archive base name | 아카이브 베이스 이름
     * @param version            Version string | 버전 문자열
     * @param combinedExtraFiles Files to include in the JAR | 포함할 추가 파일 세트
     */
    static void configureShadowIntegration(Project project,
            org.gradle.api.provider.Provider<Boolean> publishing, String archiveBaseName, String version,
            Set<String> combinedExtraFiles) {
        org.gradle.api.Task shadowTask = project.getTasks().findByName("shadowJar");
        if (shadowTask == null) {
            warn(project, "⚠️  [Shadow] shadowJar 태스크를 찾을 수 없습니다.", "⚠️  [Shadow] shadowJar task not found.");
            return;
        }

        if (shadowTask instanceof com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar shadowJar) {
            configureShadowJar(project, shadowJar, publishing, archiveBaseName, version, combinedExtraFiles);
        } else {
            warn(project, "⚠️ [Shadow] 태스크가 ShadowJar 타입이 아닙니다. 설정이 무시될 수 있습니다.",
                    "⚠️ [Shadow] Task is not of type ShadowJar. Settings may be ignored.");
        }

        // 7. Shadow JAR 검증 태스크 등록 (사용자 설정 시) - 모든 모드 공통
        registerTestArtifactTask(project, shadowTask);

        // 8. [Shadow] Outgoing Artifact 교체 (Project Dependency용)
        // 만약 이 프로젝트가 'shadedPackagePrefix'를 가지고 있다면,
        // 다른 프로젝트가 이 프로젝트를 의존성으로 참조할 때 Standard JAR 대신 Shadow JAR를 가져가도록 설정한다.
        info(project, "🔧 [Shadow] Outgoing Artifact를 Shadow JAR로 교체합니다. (Project Dependencies용)",
                "🔧 [Shadow] Replacing the outgoing artifact with the Shadow JAR (for project dependencies).");

        // Helper to replace artifacts
        org.gradle.api.Action<org.gradle.api.artifacts.Configuration> replaceArtifact = conf -> {
            conf.getOutgoing().getArtifacts().clear();
            conf.getOutgoing().artifact(shadowTask);
        };

        project.getConfigurations().named("apiElements").configure(replaceArtifact);
        project.getConfigurations().named("runtimeElements").configure(replaceArtifact);
    }

    /**
     * Configures the {@code shadowJar} task: dependencies are merged and relocated under {@code shadedPackagePrefix}.
     * When publishing, {@code api} dependencies stay out of the JAR (they go to the POM); otherwise they are merged too.
     * <p>
     * The configuration is the same whatever task is run, so {@code check} and {@code testArtifact} verify the JAR that
     * {@code build} makes. Resolving and scanning the dependencies waits until {@code shadowJar} is known to run.
     * </p>
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@code shadowJar} 태스크를 설정합니다: 의존성을 합치고 {@code shadedPackagePrefix} 아래로 재배치합니다. 배포할 때는 {@code api}
     * 의존성을 JAR 에서 빼고(POM 에 들어감), 그 밖에는 함께 합칩니다.
     * <p>
     * 어떤 태스크를 실행해도 설정이 같으므로 {@code check}·{@code testArtifact} 가 {@code build} 와 같은 JAR 를 검증합니다. 의존성 해석과
     * 스캔은 {@code shadowJar} 가 실제로 실행될 때만 합니다.
     * </p>
     *
     * <p>
     * <b>[Conditional Relocation]</b><br>
     * 프로젝트의 {@code ext.shadedPackagePrefix} 속성이 설정된 경우에만 패키지 재배치(Relocation)를 수행합니다.<br>
     * 설정 예시 (build.gradle): {@code ext { shadedPackagePrefix = "io.github.devers2.s2util.shaded" }}
     * </p>
     *
     * @param project         The Gradle project instance | Gradle 프로젝트 객체
     * @param shadowJar       Shadow JAR task | Shadow JAR 태스크
     * @param publishing      Whether this build publishes | 배포 여부
     * @param archiveBaseName Archive base name | 아카이브 기본 이름
     * @param version         Project version | 버전
     * @param extraFiles      Set of extra files to include | 추가 파일 목록
     */
    private static void configureShadowJar(Project project,
            com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar shadowJar,
            org.gradle.api.provider.Provider<Boolean> publishing, String archiveBaseName, String version,
            Set<String> extraFiles) {
        // jar 태스크의 출력 경로를 분리하여 shadowJar와 파일명이 겹치지 않게 한다. (Classifier 대신 폴더 분리)
        // 단, Gradle Plugin 프로젝트의 경우 메타데이터 유효성 검사 오류 방지를 위해 분리를 피한다.
        boolean gradlePlugin = project.getPluginManager().hasPlugin("java-gradle-plugin");
        if (!gradlePlugin) {
            project.getTasks().named("jar", Jar.class, jar -> {
                jar.getDestinationDirectory().set(project.getLayout().getBuildDirectory().dir("libs/original"));
            });
        }

        // shadowJar 태스크 설정: 메인 아티팩트 이름 사용
        shadowJar.getArchiveBaseName().set(archiveBaseName);
        // Gradle Plugin 프로젝트의 경우 메타데이터 충돌 방지를 위해 -shaded classifier 사용
        shadowJar.getArchiveClassifier().set(gradlePlugin ? "shaded" : "");
        shadowJar.mustRunAfter(project.getTasks().named("jar"));

        // assemble이 shadowJar에 의존하도록 보장
        project.getTasks().named("assemble").configure(assemble -> assemble.dependsOn(shadowJar));

        // startShadowScripts 태스크 의존성 해결 (Lazy Configuration)
        project.getTasks().configureEach(task -> {
            if ("startShadowScripts".equals(task.getName())) {
                task.dependsOn("jar");
            }
        });

        org.gradle.api.artifacts.Configuration runtimeClasspath = project.getConfigurations()
                .findByName("runtimeClasspath");
        if (runtimeClasspath != null) {
            shadowJar.getConfigurations().add(runtimeClasspath);
        }

        // 추가 파일 (licenses, META-INF, readme.md) 포함
        includeExtraFiles(shadowJar, project, extraFiles);

        applyManifest(shadowJar, project, version);

        // 중복 파일 처리 전략
        shadowJar.setDuplicatesStrategy(DuplicatesStrategy.EXCLUDE);

        // 서비스 파일과 Spring 등록 파일은 병합한다. 재배치한 클래스 이름도 이때 파일 이름·내용에 반영된다. EXCLUDE 면 중복이 병합 전에 버려지므로
        // 이 파일들만 INCLUDE 로 둔다 (Groovy 확장 모듈은 형식이 달라 병합 대상이 아님)
        shadowJar.mergeServiceFiles();
        shadowJar.transform(new SpringFilesTransformer());
        shadowJar.filesMatching(RegistrationFiles.PATTERNS, details -> {
            if (!RegistrationFiles.GROOVY_EXTENSION_MODULE.equals(details.getPath())) {
                details.setDuplicatesStrategy(DuplicatesStrategy.INCLUDE);
            }
        });

        project.getGradle().getTaskGraph().whenReady(graph -> {
            if (!graph.hasTask(shadowJar)) {
                return;
            }
            if (publishing.get()) {
                info(project, "🔧 [Shadow] 배포 모드: api 의존성은 JAR 에서 빼고 POM 에 넣습니다.",
                        "🔧 [Shadow] Publishing Mode: api dependencies stay out of the JAR and go to the POM.");
                Set<String> apiIds = getApiArtifactIDs(project);
                // Spec을 통한 제외: Shadow는 내부적으로 ResolvedDependency를 사용하므로 Spec<ResolvedDependency>로 매칭
                shadowJar.dependencies(spec -> spec.exclude(
                        (org.gradle.api.specs.Spec<org.gradle.api.artifacts.ResolvedDependency>) dependency -> apiIds
                                .contains(dependency.getModuleGroup() + ":" + dependency.getModuleName())));
                info(project, "✅ [Shadow] API 의존성(전이 포함) " + apiIds.size() + "개를 Shadow JAR에서 제외했습니다.",
                        "✅ [Shadow] Excluded " + apiIds.size()
                                + " API dependencies (including transitive) from Shadow JAR.");
            } else {
                info(project, "🔧 [Shadow] 빌드 모드: 모든 의존성을 JAR 에 합칩니다.",
                        "🔧 [Shadow] Build Mode: Merging all dependencies into the JAR.");
                preferResolvedVersions(shadowJar, runtimeClasspath);
            }
            applyRelocations(project, shadowJar, shadedPackagePrefix(project));
        });
    }

    /**
     * Merges the libraries this project resolved to another version before everything else. The JAR of a local project may be
     * a Fat JAR carrying the old version, and of two files with the same path the first one is kept.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 이 프로젝트가 다른 버전으로 해석한 라이브러리를 가장 먼저 합칩니다. 로컬 프로젝트의 JAR 는 옛 버전이 든 Fat JAR 일 수 있고, 경로가 같은
     * 파일은 먼저 들어온 것만 남기 때문입니다.
     *
     * @param shadowJar        Shadow JAR task | Shadow JAR 태스크
     * @param runtimeClasspath The merged configuration, or null | 합치는 configuration, 없으면 null
     */
    private static void preferResolvedVersions(com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar shadowJar,
            org.gradle.api.artifacts.Configuration runtimeClasspath) {
        if (runtimeClasspath == null) {
            return;
        }
        var incoming = runtimeClasspath.getIncoming();
        Set<File> resolved = FatJarPackaging.filesResolvedToAnotherVersion(incoming.getArtifacts().getArtifacts(),
                incoming.getResolutionResult().getRoot());
        // 사용자가 dependencies { exclude … } 로 뺀 것은 여기 없으므로 다시 들어가지 않는다
        Set<File> included = new LinkedHashSet<>(shadowJar.getIncludedDependencies().getFiles());
        Set<File> ordered = new LinkedHashSet<>(resolved);
        ordered.retainAll(included);
        if (!ordered.isEmpty()) {
            ordered.addAll(included);
            shadowJar.getIncludedDependencies().setFrom(ordered);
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
    static void registerTestArtifactTask(Project project, org.gradle.api.Task shadowJar) {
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
    static void configurePublishingForShadow(Project project) {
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
                        // 태스크가 없으면 여기서 실패한다 (경고만 하면 JAR 없이 배포됨)
                        publication.artifact(project.getTasks().named("shadowJar"));

                        // Sources JAR 처리 (Lazy Configuration 사용)
                        try {
                            org.gradle.api.tasks.TaskProvider<?> sourcesJarProvider = project.getTasks()
                                    .named("sourcesJar");

                            if (determineSourceJarStatus(project)) {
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

                                        appendApiDependencies(project, apiConfig, root, dependenciesNode);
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
     * Writes the {@code api} dependencies into a POM: platforms go to {@code dependencyManagement} as imported BOMs, a
     * dependency without a version gets the resolved one, and a local project gets the coordinates it publishes.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * {@code api} 의존성을 POM 에 씁니다: platform 은 {@code dependencyManagement} 에 가져올 BOM 으로, 버전을 적지 않은 의존성은 해석된
     * 버전으로, 로컬 프로젝트는 그 프로젝트가 배포하는 좌표로 씁니다.
     *
     * @param project          The Gradle project instance | Gradle 프로젝트 객체
     * @param apiConfig        The {@code api} configuration | {@code api} configuration
     * @param root             POM root node | POM 루트 노드
     * @param dependenciesNode {@code <dependencies>} node | {@code <dependencies>} 노드
     */
    private static void appendApiDependencies(Project project, org.gradle.api.artifacts.Configuration apiConfig,
            groovy.util.Node root, groovy.util.Node dependenciesNode) {
        Map<String, String> resolvedVersions = null;
        for (Dependency dep : apiConfig.getAllDependencies()) {
            String g = dep.getGroup();
            String a = dep.getName();
            String v = dep.getVersion();

            // Project Dependency 처리
            if (dep instanceof org.gradle.api.artifacts.ProjectDependency projectDependency) {
                Project target = project.findProject(projectDependency.getPath());
                var publishing = target == null ? null
                        : target.getExtensions().findByType(org.gradle.api.publish.PublishingExtension.class);
                if (publishing != null && publishing.getPublications().findByName("mavenJava") instanceof MavenPublication published) {
                    g = published.getGroupId();
                    a = published.getArtifactId();
                    v = published.getVersion();
                }
            }

            if (g == null || a == null || "unspecified".equals(a)) {
                continue;
            }

            if (isPlatform(dep)) {
                appendImportedBom(root, g, a, v);
                continue;
            }

            if (v == null || v.isEmpty()) {
                // 버전을 BOM 이 정하는 의존성 | Version managed by a BOM
                if (resolvedVersions == null) {
                    resolvedVersions = new HashMap<>();
                    for (ResolvedArtifact artifact : project.getConfigurations().getByName("runtimeClasspath")
                            .getResolvedConfiguration().getResolvedArtifacts()) {
                        var id = artifact.getModuleVersion().getId();
                        resolvedVersions.put(id.getGroup() + ":" + id.getName(), id.getVersion());
                    }
                }
                v = resolvedVersions.get(g + ":" + a);
            }

            groovy.util.Node depNode = dependenciesNode.appendNode("dependency");
            depNode.appendNode("groupId", g);
            depNode.appendNode("artifactId", a);
            if (v != null && !v.isEmpty() && !"unspecified".equals(v)) {
                depNode.appendNode("version", v);
            }
            depNode.appendNode("scope", "compile");
        }
    }

    /** Whether a dependency is a platform (BOM) | platform(BOM) 의존성인지 */
    private static boolean isPlatform(Dependency dependency) {
        var category = dependency instanceof org.gradle.api.artifacts.ModuleDependency module
                ? module.getAttributes().getAttribute(org.gradle.api.attributes.Category.CATEGORY_ATTRIBUTE)
                : null;
        return category != null && (category.getName().equals(org.gradle.api.attributes.Category.REGULAR_PLATFORM)
                || category.getName().equals(org.gradle.api.attributes.Category.ENFORCED_PLATFORM));
    }

    /** Adds a BOM import to {@code dependencyManagement} unless it is there already | 아직 없으면 dependencyManagement 에 BOM 을 추가 */
    private static void appendImportedBom(groovy.util.Node root, String group, String artifact, String version) {
        groovy.util.Node management = childNode(root, "dependencyManagement");
        groovy.util.Node dependencies = childNode(management, "dependencies");
        for (Object child : dependencies.children()) {
            if (child instanceof groovy.util.Node node && group.equals(childText(node, "groupId"))
                    && artifact.equals(childText(node, "artifactId"))) {
                return;
            }
        }
        groovy.util.Node bom = dependencies.appendNode("dependency");
        bom.appendNode("groupId", group);
        bom.appendNode("artifactId", artifact);
        if (version != null && !version.isEmpty()) {
            bom.appendNode("version", version);
        }
        bom.appendNode("type", "pom");
        bom.appendNode("scope", "import");
    }

    /** The first child with this name, created when missing | 이름이 같은 첫 자식 노드, 없으면 만든다 */
    private static groovy.util.Node childNode(groovy.util.Node parent, String name) {
        List<?> found = (List<?>) parent.get(name);
        return found.isEmpty() ? parent.appendNode(name) : (groovy.util.Node) found.get(0);
    }

    private static String childText(groovy.util.Node parent, String name) {
        List<?> found = (List<?>) parent.get(name);
        return found.isEmpty() ? null : ((groovy.util.Node) found.get(0)).text();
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
        Set<String> keptPackages = extractApiPackages(project);
        // 의존성과 앞 2단계가 같은 프로젝트 자신의 패키지(com.acme.app)도 옮기지 않는다 (공개 클래스 이름이 바뀌어 사용하는 쪽에서 깨짐)
        keptPackages.addAll(sourcePackages(project));
        for (String pkg : extractPackagesToRelocate(project)) {
            String toPackage = prefix + "." + pkg;
            List<String> excludes = keptPackages.stream()
                    .filter(kept -> kept.equals(pkg) || kept.startsWith(pkg + "."))
                    .sorted()
                    .map(kept -> kept + ".*")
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
                info(project, "   ↳ api·자기 패키지 제외: " + excludes,
                        "   ↳ Excluding api and own packages: " + excludes);
            }
        }
    }

    /**
     * Packages that have source files in the main source set (by folder), so they are known before anything is compiled.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * main 소스셋에 소스 파일이 있는 패키지(폴더 기준)를 반환합니다. 컴파일하기 전에도 알 수 있습니다.
     *
     * @param project The Gradle project instance, or null | Gradle 프로젝트 객체, 없으면 null
     * @return Package names | 패키지 이름
     */
    private static Set<String> sourcePackages(Project project) {
        Set<String> packages = new HashSet<>();
        SourceSetContainer sourceSets = project == null ? null
                : project.getExtensions().findByType(SourceSetContainer.class);
        SourceSet main = sourceSets == null ? null : sourceSets.findByName("main");
        if (main == null) {
            return packages;
        }
        main.getAllSource().visit(file -> {
            if (!file.isDirectory() && file.getName().matches(".+\\.(java|kt|groovy|scala)")) {
                String folder = file.getRelativePath().getParent().getPathString();
                if (!folder.isEmpty()) {
                    packages.add(folder.replace('/', '.'));
                }
            }
        });
        return packages;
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
        for (ResolvedArtifact artifact : runtimeConfig.getResolvedConfiguration().getResolvedArtifacts()) {
            String id = artifact.getModuleVersion().getId().getGroup() + ":"
                    + artifact.getModuleVersion().getId().getName();
            if (!apiIds.contains(id)) {
                continue;
            }
            // 로컬 프로젝트의 JAR 는 아직 만들어지지 않았을 수 있으므로 소스에서 패키지를 찾는다
            if (artifact.getId().getComponentIdentifier() instanceof ProjectComponentIdentifier projectId) {
                packages.addAll(sourcePackages(FatJarPackaging.localProject(project, projectId)));
            }
            File file = artifact.getFile();
            if (file.isFile() && file.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                scanJarForPackages(file, packages, false);
            }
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
            for (ResolvedArtifact artifact : runtimeConfig.getResolvedConfiguration().getResolvedArtifacts()) {
                String id = artifact.getModuleVersion().getId().getGroup() + ":"
                        + artifact.getModuleVersion().getId().getName();

                // 대상 아티팩트만 스캔
                if (!targetArtifactIds.contains(id))
                    continue;

                File file = artifact.getFile();
                if (!file.exists() || !file.getName().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    continue;

                info(project, "📦 [Shadow] JAR 스캔 중: " + file.getName() + " (" + id + ")",
                        "📦 [Shadow] Scanning JAR: " + file.getName() + " (" + id + ")");
                scanJarForPackages(file, packagesToRelocate, true);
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
            for (ResolvedArtifact artifact : runtimeConfig.getResolvedConfiguration().getResolvedArtifacts()) {
                String id = artifact.getModuleVersion().getId().getGroup() + ":"
                        + artifact.getModuleVersion().getId().getName();
                if (apiDependencyIds.contains(id))
                    continue;
                if (artifact.getId().getComponentIdentifier() instanceof ProjectComponentIdentifier)
                    continue;
                relocatableIds.add(id);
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
        org.gradle.api.artifacts.Configuration apiConfig = project.getConfigurations().findByName("api");
        if (apiConfig != null) {
            org.gradle.api.artifacts.Configuration resolvableApi = project.getConfigurations().detachedConfiguration();
            resolvableApi.getDependencies().addAll(apiConfig.getAllDependencies());
            resolvableApi.attributes(attrs -> {
                attrs.attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE, project.getObjects().named(
                        org.gradle.api.attributes.Usage.class, org.gradle.api.attributes.Usage.JAVA_RUNTIME));
            });
            resolvableApi.setTransitive(true);
            for (ResolvedArtifact artifact : resolvableApi.getResolvedConfiguration().getResolvedArtifacts()) {
                apiDependencyIds.add(artifact.getModuleVersion().getId().getGroup() + ":"
                        + artifact.getModuleVersion().getId().getName());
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
     * @param jarFile  The JAR file to scan | 스캔할 JAR 파일
     * @param packages Set to store extracted packages | 추출된 패키지를 저장할 집합
     * @param topLevel {@code true} for top-level packages only | 최상위 패키지만 담으면 {@code true}
     */
    private static void scanJarForPackages(File jarFile, Set<String> packages, boolean topLevel) {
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
            // 일부만 재배치된 JAR 가 배포되지 않도록 경고로 넘기지 않고 실패시킨다
            throw new org.gradle.api.GradleException(isKorean()
                    ? "❌ [Shadow] JAR 스캔 실패 (" + jarFile + "): " + e.getMessage()
                    : "❌ [Shadow] JAR scan failed (" + jarFile + "): " + e.getMessage(), e);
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
}
