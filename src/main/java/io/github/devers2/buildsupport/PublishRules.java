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

import static io.github.devers2.buildsupport.S2BuildUtils.isKorean;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.execution.TaskExecutionGraph;
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository;

/**
 * Stops a publish to a remote repository that does not fit the version. Runs before any task, so nothing is uploaded.
 * Keep the branch check in step with the inline copy in {@code build.gradle.kts}.
 * <ul>
 * <li>With {@code ext.snapshotBranch} and {@code ext.releaseBranch} set, a snapshot is published only from the first branch
 * and a release only from the second, without uncommitted changes.</li>
 * <li>A release must not depend on a snapshot, which can change or disappear later.</li>
 * </ul>
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * 버전과 맞지 않는 원격 배포를 멈춥니다. 어떤 태스크보다 먼저 확인하므로 아무것도 올라가지 않습니다.
 * 브랜치 확인은 {@code build.gradle.kts} 의 인라인 구현과 서로 맞춰 둡니다.
 * <ul>
 * <li>{@code ext.snapshotBranch}·{@code ext.releaseBranch} 를 정하면, 스냅샷은 앞의 브랜치에서만, 정식 번호는 뒤의 브랜치에서 커밋하지 않은 변경이
 * 없을 때만 올립니다.</li>
 * <li>정식 번호는 나중에 바뀌거나 없어질 수 있는 스냅샷에 의존할 수 없습니다.</li>
 * </ul>
 */
final class PublishRules {

    private PublishRules() {}

    /** 같은 번호로 다시 올릴 수 있는 개발 중 버전인지 */
    static boolean isSnapshot(Object version) {
        return version != null && version.toString().endsWith("-SNAPSHOT");
    }

    static void check(Project project, TaskExecutionGraph graph) {
        graph.getAllTasks().stream()
                .filter(task -> task.getProject() == project)
                .filter(PublishToMavenRepository.class::isInstance)
                .map(PublishToMavenRepository.class::cast)
                .filter(task -> task.getRepository() != null && !isLocalFolder(task.getRepository().getUrl()))
                .map(task -> task.getPublication().getVersion())
                .distinct()
                .forEach(version -> check(project, version));
    }

    private static boolean isLocalFolder(URI url) {
        return url != null && "file".equals(url.getScheme());
    }

    private static void check(Project project, String version) {
        boolean snapshot = isSnapshot(version);
        Object branch = S2BuildUtils.setting(project, snapshot ? "snapshotBranch" : "releaseBranch");
        if (branch != null && !branch.toString().isBlank()) {
            String current = git(project, "rev-parse", "--abbrev-ref", "HEAD");
            if (!branch.toString().equals(current)) {
                throw new GradleException(isKorean()
                        ? "❌ [배포] " + version + " 은(는) " + (snapshot ? "스냅샷" : "정식 버전") + "이라 '" + branch
                                + "' 브랜치에서만 올립니다 (지금: " + current + ")."
                        : "❌ [Publishing] " + version + " is a " + (snapshot ? "snapshot" : "release") + ", published only from the '"
                                + branch + "' branch (current: " + current + ").");
            }
            // 빌드가 방금 고친 파일(README 의 버전 등)도 여기서 걸린다
            String changes = snapshot ? "" : git(project, "status", "--porcelain");
            if (!changes.isEmpty()) {
                throw new GradleException(isKorean()
                        ? "❌ [배포] 커밋하지 않은 변경이 있어 정식 버전 " + version + " 을(를) 올리지 않습니다:\n" + changes
                        : "❌ [Publishing] The release " + version + " is not published because of uncommitted changes:\n" + changes);
            }
        }
        if (!snapshot) {
            List<String> snapshots = snapshotDependencies(project);
            if (!snapshots.isEmpty()) {
                throw new GradleException(isKorean()
                        ? "❌ [배포] 정식 버전 " + version + " 이(가) 스냅샷에 의존해 올리지 않습니다: " + snapshots + ". 그 라이브러리의 정식 버전을 먼저 올리고 번호를 바꾸세요."
                        : "❌ [Publishing] The release " + version + " depends on snapshots, so it is not published: " + snapshots
                                + ". Release those libraries first and use their release versions.");
            }
        }
    }

    /** 배포하는 POM 에 적히는 의존성(apiElements·runtimeElements 와 선택 기능의 같은 것) 가운데 스냅샷 */
    private static List<String> snapshotDependencies(Project project) {
        return project.getConfigurations().stream()
                .filter(configuration -> configuration.isCanBeConsumed() && configuration.getName().endsWith("Elements"))
                .flatMap(configuration -> configuration.getAllDependencies().stream())
                .filter(dependency -> isSnapshot(dependency.getVersion()))
                .map(dependency -> dependency.getGroup() + ":" + dependency.getName() + ":" + dependency.getVersion())
                .distinct().toList();
    }

    private static String git(Project project, String... arguments) {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(Arrays.asList(arguments));
        return project.getProviders().exec(spec -> {
            spec.workingDir(project.getProjectDir());
            spec.commandLine(command);
        }).getStandardOutput().getAsText().get().trim();
    }
}
