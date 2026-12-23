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
import static io.github.devers2.buildsupport.S2BuildUtils.isKorean;
import static io.github.devers2.buildsupport.S2BuildUtils.isTrue;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.gradle.api.Project;

/**
 * Decides whether a sources JAR is made, and stops a publish the decision does not fit.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * 소스 JAR 를 만들지 판단하고, 판단과 맞지 않는 배포를 멈춥니다.
 */
final class SourcesJarPolicy {

    private SourcesJarPolicy() {}

    /** {@link S2BuildUtils#determineSourceJarStatus(Project)} 구현 */
    static boolean determineSourceJarStatus(Project project) {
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
            rootProject.getExtensions().getExtraProperties().set(SOURCE_JAR_COMPUTED_KEY, true);
            return true;
        }

        // 대상을 적지 않은 publish 는 모든 리포지토리로 올라가므로 CentralPortal 이 있으면 Central 배포이기도 하다.
        // 다른 프로젝트는 Central 에 올리지 않을 수 있으므로 루트 설정에는 저장하지 않는다
        if (hasCentralPortal(project)
                && taskNames.stream().anyMatch(name -> name.substring(name.lastIndexOf(':') + 1).equals("publish"))) {
            return true;
        }

        // 2. 기존 설정 확인 (이미 true로 설정되어 있으면 유지)
        var rootExtra = rootProject.getExtensions().getExtraProperties();
        if (rootExtra.has("enableSourceJar") && isTrue(rootExtra.get("enableSourceJar"))) {
            // 이미 활성화된 상태라면 유지
            return true;
        }
        if (Boolean.FALSE.equals(userSourceJarSetting(rootProject))) {
            // 사용자가 직접 false 로 지정함
            return false;
        }

        // 3. Remote Publish 여부 확인
        boolean isRemotePublish = isRemotePublishRequested(taskNames);

        boolean enableSourceJar;
        String reasonKo;
        String reasonEn;

        if (isRemotePublish) {
            // GitHub Packages 등의 원격 배포
            // 문자열이 아닌 값(-P 가 아닌 ext 로 넣은 URI 등)도 읽도록 캐스팅하지 않고 문자열로 바꾼다
            String repoBaseUrl = java.util.Objects.toString(rootProject.findProperty("REPO_BASE_URL"), null);
            String githubToken = java.util.Objects.toString(rootProject.findProperty("GITHUB_TOKEN"), null);

            if (repoBaseUrl != null && githubToken != null) {
                boolean isPrivate = GitHubPackagesClient.isRepoPrivate(repoBaseUrl, githubToken);
                if (isPrivate) {
                    enableSourceJar = true;
                    reasonKo = "비공개 리포지토리";
                    reasonEn = "private repository";
                } else {
                    enableSourceJar = false;
                    reasonKo = "공개 리포지토리 - 소스 비공개";
                    reasonEn = "public repository, sources are not published";
                }
            } else {
                // 정보가 없으면 기본적으로 생성 안 함 (안전하게)
                enableSourceJar = false;
                reasonKo = "리포지토리 정보 부족";
                reasonEn = "repository information is missing";
            }
        } else {
            // 4. 로컬 빌드/테스트
            // 사용자의 요청으로 로컬 빌드 시에는 무조건 소스 JAR 생성 활성화
            enableSourceJar = true;
            reasonKo = "로컬 빌드 시 항상 생성";
            reasonEn = "always generated for local builds";
        }

        // 결과 저장 및 로깅
        rootExtra.set("enableSourceJar", enableSourceJar);
        rootExtra.set(SOURCE_JAR_COMPUTED_KEY, enableSourceJar);

        if (enableSourceJar) {
            info(project, "📦 [설정] 소스 JAR 생성 활성화: " + reasonKo,
                    "📦 [Config] Source JAR generation enabled: " + reasonEn);
        } else {
            info(project, "🚫 [설정] 소스 JAR 생성 비활성화: " + reasonKo,
                    "🚫 [Config] Source JAR generation disabled: " + reasonEn);
        }

        return enableSourceJar;
    }

    /** What {@link #determineSourceJarStatus(Project)} stored in {@code enableSourceJar}, to tell it from the user's value | 계산해 저장한 값 (사용자가 지정한 값과 구분) */
    private static final String SOURCE_JAR_COMPUTED_KEY = "__s2BuildSupport_sourceJarComputed";

    /** Set while the sources JAR was left out, so it is reconsidered when a repository is added | 소스 JAR 를 뺀 상태 표시 (리포지토리가 추가되면 다시 판단) */
    static final String SOURCE_JAR_PENDING_KEY = "__s2BuildSupport_sourceJarPending";

    /** The {@code enableSourceJar} the user set on the root project, or null | 사용자가 루트에 직접 지정한 값, 없으면 null */
    private static Boolean userSourceJarSetting(Project rootProject) {
        var extra = rootProject.getExtensions().getExtraProperties();
        if (!extra.has("enableSourceJar") || extra.get("enableSourceJar") == null) {
            return null;
        }
        boolean value = isTrue(extra.get("enableSourceJar"));
        boolean computed = extra.has(SOURCE_JAR_COMPUTED_KEY)
                && Boolean.valueOf(value).equals(extra.get(SOURCE_JAR_COMPUTED_KEY));
        return computed ? null : value;
    }

    /** Whether a requested task name publishes somewhere other than the local Maven repository | 로컬 Maven 저장소가 아닌 곳으로 배포하는 이름이 있는지 */
    private static boolean isRemotePublishRequested(List<String> taskNames) {
        return taskNames.stream().map(name -> name.toLowerCase(Locale.ROOT))
                .anyMatch(name -> name.contains("publish") && !name.contains("mavenlocal"));
    }

    private static boolean hasCentralPortal(Project project) {
        var publishing = project.getExtensions().findByType(org.gradle.api.publish.PublishingExtension.class);
        return publishing != null && publishing.getRepositories().findByName("CentralPortal") != null;
    }

    /**
     * Decides again whether to add the sources JAR once a repository is declared: {@link S2BuildUtils#configurePublishArtifacts(Project)}
     * may run before the repository is known, and would then leave the sources out for lack of information.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 리포지토리가 선언된 뒤 소스 JAR 생성 여부를 다시 판단합니다. {@link S2BuildUtils#configurePublishArtifacts(Project)}가 리포지토리보다 먼저 불리면
     * 정보가 없어 소스 JAR 를 빼기 때문입니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     */
    static void reconsiderSourcesJar(Project project) {
        var extra = project.getExtensions().getExtraProperties();
        if (extra.has(SOURCE_JAR_PENDING_KEY) && isTrue(extra.get(SOURCE_JAR_PENDING_KEY))
                && determineSourceJarStatus(project)) {
            project.getExtensions().getByType(org.gradle.api.plugins.JavaPluginExtension.class).withSourcesJar();
            extra.set(SOURCE_JAR_PENDING_KEY, false);
        }
    }

    /**
     * Stops a publish whose sources JAR decision does not fit where it really goes. The decision is made from the typed task
     * names, before the tasks to run are known, so an abbreviated name or a task depending on a publish task can be missed.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 소스 JAR 판단이 실제 배포 대상과 맞지 않으면 배포를 멈춥니다. 판단은 실행할 태스크가 정해지기 전에 명령에 적은 이름으로 하므로, 축약
     * 이름이나 publish 태스크에 의존하는 태스크는 놓칠 수 있습니다.
     *
     * @param project The Gradle project instance | Gradle 프로젝트 객체
     * @param graph   The tasks to run | 실행할 태스크
     */
    static void checkSourcesJarDecision(Project project, org.gradle.api.execution.TaskExecutionGraph graph) {
        List<org.gradle.api.publish.maven.tasks.PublishToMavenRepository> publishTasks = graph.getAllTasks().stream()
                .filter(task -> task.getProject() == project)
                .filter(org.gradle.api.publish.maven.tasks.PublishToMavenRepository.class::isInstance)
                .map(org.gradle.api.publish.maven.tasks.PublishToMavenRepository.class::cast)
                .filter(task -> task.getRepository() != null && !task.getPublication().getArtifacts().isEmpty())
                .toList();
        // Central 에도 올리면 소스가 어차피 공개되므로 다른 리포지토리는 확인하지 않는다
        boolean toCentral = publishTasks.stream().anyMatch(task -> "CentralPortal".equals(task.getRepository().getName()));
        for (var publish : publishTasks) {
            boolean hasSources = publish.getPublication().getArtifacts().stream()
                    .anyMatch(artifact -> "sources".equals(artifact.getClassifier()));
            if ("CentralPortal".equals(publish.getRepository().getName())) {
                if (!hasSources) {
                    throw new org.gradle.api.GradleException(isKorean()
                            ? "❌ [배포] Maven Central 은 소스 JAR 가 필요한데 " + publish.getPath()
                                    + " 에 없습니다. publishToMavenCentral 처럼 Central 이 들어간 태스크 이름을 줄이지 말고 실행하세요."
                            : "❌ [Publishing] Maven Central requires a sources JAR, but " + publish.getPath()
                                    + " has none. Run a task whose full name contains Central, such as publishToMavenCentral.");
                }
                continue;
            }
            java.net.URI url = publish.getRepository().getUrl();
            if (hasSources && !toCentral && "maven.pkg.github.com".equals(url.getHost())
                    && !isRemotePublishRequested(project.getGradle().getStartParameter().getTaskNames())
                    && !Boolean.TRUE.equals(userSourceJarSetting(project.getRootProject()))
                    && !GitHubPackagesClient.isRepoPrivate(url.toString(), java.util.Objects
                            .toString(project.getRootProject().findProperty("GITHUB_TOKEN"), null))) {
                throw new org.gradle.api.GradleException(isKorean()
                        ? "❌ [배포] 비공개로 확인되지 않은 리포지토리(" + url + ")에 소스 JAR 가 올라가게 되어 멈춥니다. publish 가 들어간 태스크 이름을 "
                                + "줄이지 말고 실행하거나, 의도한 것이면 루트에 ext.enableSourceJar = true 를 지정하세요."
                        : "❌ [Publishing] Stopped: the sources JAR would go to a repository not known to be private (" + url
                                + "). Run the full task name containing publish, or set ext.enableSourceJar = true on the root "
                                + "project if this is intended.");
            }
        }
    }
}
