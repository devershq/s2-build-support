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

import static io.github.devers2.buildsupport.S2BuildUtils.applyManifest;
import static io.github.devers2.buildsupport.S2BuildUtils.includeExtraFiles;
import static io.github.devers2.buildsupport.S2BuildUtils.isTrue;
import static io.github.devers2.buildsupport.S2BuildUtils.setting;
import static io.github.devers2.buildsupport.S2BuildUtils.warn;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;

import org.gradle.api.Project;
import org.gradle.api.artifacts.Dependency;
import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.artifacts.result.ResolvedArtifactResult;
import org.gradle.api.file.DuplicatesStrategy;
import org.gradle.api.tasks.bundling.Jar;

/**
 * Standard mode: the Fat JAR for local builds and the plain JAR for publishing.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * 표준 모드 구현입니다: 로컬 빌드용 Fat JAR 와 배포용 일반 JAR.
 */
final class FatJarPackaging {

    private FatJarPackaging() {}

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
     * @param publishing         Whether this build publishes | 배포 여부
     * @param version            Version string | 버전 문자열
     * @param combinedExtraFiles Files to include in the JAR | 포함할 추가 파일 세트
     */
    static void configureStandardMode(Project project, org.gradle.api.provider.Provider<Boolean> publishing,
            String version, Set<String> combinedExtraFiles) {
        // Fat JAR 생성 여부 결정 (배포 시에는 항상 Standard JAR)
        Object buildFatJarSetting = setting(project, "buildFatJar");
        final boolean fatJarWanted = buildFatJarSetting == null || isTrue(buildFatJarSetting);
        final org.gradle.api.provider.Provider<Boolean> buildFatJar = publishing.map(publish -> fatJarWanted && !publish);

        project.getGradle().getTaskGraph().whenReady(graph -> {
            // [안전장치] 배포(publish) 중에는 사용자가 buildFatJar=true를 명시하더라도 강제로 무시한다.
            // Fat JAR를 그대로 배포하면 POM에는 implementation 의존성이 runtime scope로 남아있는 채로
            // 전이 의존성이 전파되는데, JAR 안에도 동일 클래스가 포함되어 있어 소비자 클래스패스에서
            // 클래스 중복/충돌이 발생할 수 있다.
            if (buildFatJarSetting != null && fatJarWanted && publishing.get()) {
                warn(
                        project,
                        "⚠️ [Packaging] 배포(publish) 중에는 'buildFatJar=true' 설정이 무시되고 Standard JAR로 강제 전환됩니다. " +
                                "Fat JAR를 배포하면 POM의 전이 의존성과 겹쳐 소비자 클래스패스에서 클래스 중복이 발생할 수 있습니다.",
                        "⚠️ [Packaging] 'buildFatJar=true' is ignored during publishing and forced to Standard JAR. " +
                                "Publishing a Fat JAR alongside POM transitive dependencies can cause duplicate classes on consumers' classpath.");
            }
            if (buildFatJar.get()) {
                project.getLogger().lifecycle("🚀 [Packaging] Mode: Fat JAR (Includes all dependencies)");
                // 합친 의존성에 Multi-Release JAR(예: jsch 의 META-INF/versions/15 EdDSA 구현)가 있으면 이 표시가 있어야
                // JVM 이 버전별 클래스를 쓴다. 없으면 기본 클래스만 쓰여 기능이 조용히 빠진다(jsch: ed25519 키 로그인 실패).
                // 버전별 폴더가 없는 JAR 에는 아무 영향이 없다.
                project.getTasks().named("jar", Jar.class)
                        .configure(task -> task.manifest(manifest -> manifest.attributes(Map.of("Multi-Release", "true"))));
            } else {
                project.getLogger().lifecycle("🚀 [Packaging] Mode: Standard JAR (Dependencies excluded for publishing)");
            }
        });

        // Dependency license files, kept per dependency so none is dropped as a duplicate | 의존성 라이선스 파일을 의존성별로 보존 (중복으로 버려지지 않도록)
        final var dependencyNotices = fatJarWanted ? registerDependencyNoticesTask(project, buildFatJar) : null;
        final var serviceFiles = fatJarWanted ? registerServiceFilesTask(project, buildFatJar) : null;

        project.getTasks().named("jar", Jar.class).configure(task -> {
            // [Fix] Gradle 9.2.1+ Implicit Dependency Error 해결
            // runtimeClasspath의 의존성(프로젝트 포함)을 명시적으로 dependsOn에 추가하여 실행 순서를 보장합니다.
            // Fat JAR 여부와 관계없이 순서를 보장하는 것이 안전합니다.
            org.gradle.api.artifacts.Configuration runtimeConfig = project.getConfigurations()
                    .getByName("runtimeClasspath");
            task.dependsOn(runtimeConfig);

            if (fatJarWanted) {
                // Gradle의 증분 빌드를 위해 입력 파일(Inputs)로도 명시합니다.
                task.getInputs().files(runtimeConfig);

                var incoming = runtimeConfig.getIncoming();
                task.from(incoming.getArtifacts().getResolvedArtifacts()
                        .zip(incoming.getResolutionResult().getRootComponent(),
                                (artifacts, root) -> buildFatJar.get() ? fatJarSources(project, artifacts, root)
                                        : List.of()));
                task.into("META-INF/licenses", spec -> {
                    spec.from(dependencyNotices);
                    spec.exclude(details -> !buildFatJar.get());
                    spec.setIncludeEmptyDirs(false);
                });

                // 의존성의 서비스 파일은 fatJarSources 에서 빠지고, 프로젝트 자신의 것은 여기서 뺀 뒤 병합한 파일을 넣는다
                task.into("META-INF/services", spec -> {
                    spec.from(serviceFiles);
                    spec.exclude(details -> !buildFatJar.get());
                    spec.setIncludeEmptyDirs(false);
                });
                var ownOutput = mainOutput(project);
                task.filesMatching("META-INF/services/*", details -> {
                    if (buildFatJar.get() && ownOutput.getFiles().stream()
                            .anyMatch(dir -> details.getFile().toPath().startsWith(dir.toPath()))) {
                        details.exclude();
                    }
                });
            }

            // 추가 파일 포함
            includeExtraFiles(task, project, combinedExtraFiles);

            // 중복 파일 처리 전략
            task.setDuplicatesStrategy(DuplicatesStrategy.EXCLUDE);

            // Manifest 설정
            applyManifest(task, project, version);
        });
    }

    /**
     * The dependency contents merged into the Fat JAR, in classpath order.
     * <p>
     * Every resolved dependency is merged. The JAR of a local project may be a Fat JAR itself and carry its own copy of a
     * library; when this project resolved that library to another version, the copy is left out so the resolved version wins.
     * </p>
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * Fat JAR 에 합칠 의존성 내용을 클래스패스 순서대로 반환합니다.
     * <p>
     * 해석된 의존성은 모두 합칩니다. 로컬 프로젝트의 JAR 는 그 자체가 Fat JAR 라 라이브러리 사본을 담고 있을 수 있는데, 이 프로젝트가 그
     * 라이브러리를 다른 버전으로 해석했으면 사본을 빼서 해석된 버전이 들어가게 합니다.
     * </p>
     *
     * @param project   The Gradle project instance | Gradle 프로젝트 객체
     * @param artifacts Resolved runtime artifacts | 해석된 런타임 아티팩트
     * @param root      Root of the resolution result | 해석 결과의 루트
     * @return File trees to merge | 합칠 파일 트리
     */
    private static List<Object> fatJarSources(Project project, Set<ResolvedArtifactResult> artifacts,
            org.gradle.api.artifacts.result.ResolvedComponentResult root) {
        Set<String> resolvedEntries = new HashSet<>();
        filesResolvedToAnotherVersion(artifacts, root).forEach(file -> addLibraryEntries(file, resolvedEntries));

        List<Object> sources = new ArrayList<>();
        for (ResolvedArtifactResult artifact : artifacts) {
            File file = artifact.getFile();
            boolean localProject = artifact.getId().getComponentIdentifier() instanceof ProjectComponentIdentifier;
            // License files of dependencies go to META-INF/licenses/<module>/ instead, so they neither
            // replace this project's own (licenses/NOTICE, README.md) nor each other (META-INF/LICENSE.txt)
            // | 의존성 라이선스 파일은 META-INF/licenses/<module>/ 로 옮겨, 이 프로젝트 파일이나 서로를 덮지 않게 함
            org.gradle.api.file.FileTree tree = file.isDirectory() ? project.fileTree(file) : project.zipTree(file);
            sources.add(tree.matching(filter -> {
                filter.exclude(DEPENDENCY_NOTICE_PATTERNS);
                filter.exclude("META-INF/services/*"); // registerServiceFilesTask 가 병합해 넣는다
                if (localProject && !resolvedEntries.isEmpty()) {
                    filter.exclude(details -> !details.isDirectory()
                            && resolvedEntries.contains(details.getRelativePath().getPathString()));
                }
            }));
        }
        return sources;
    }

    /** Files of the libraries some component asked for in another version than the resolved one | 요청한 버전과 다른 버전으로 해석된 라이브러리 파일 */
    static Set<File> filesResolvedToAnotherVersion(Set<ResolvedArtifactResult> artifacts,
            org.gradle.api.artifacts.result.ResolvedComponentResult root) {
        Set<String> modules = modulesResolvedToAnotherVersion(root);
        Set<File> files = new java.util.LinkedHashSet<>();
        for (ResolvedArtifactResult artifact : artifacts) {
            if (artifact.getId().getComponentIdentifier() instanceof ModuleComponentIdentifier module
                    && modules.contains(module.getGroup() + ":" + module.getModule())) {
                files.add(artifact.getFile());
            }
        }
        return files;
    }

    /** Modules ({@code group:name}) some component asked for in another version than the resolved one | 요청한 버전과 다른 버전으로 해석된 모듈 */
    private static Set<String> modulesResolvedToAnotherVersion(
            org.gradle.api.artifacts.result.ResolvedComponentResult root) {
        Set<String> modules = new HashSet<>();
        Set<org.gradle.api.artifacts.result.ResolvedComponentResult> visited = new HashSet<>();
        var queue = new java.util.ArrayDeque<org.gradle.api.artifacts.result.ResolvedComponentResult>();
        queue.add(root);
        while (!queue.isEmpty()) {
            var component = queue.poll();
            if (!visited.add(component)) {
                continue;
            }
            for (var dependency : component.getDependencies()) {
                if (!(dependency instanceof org.gradle.api.artifacts.result.ResolvedDependencyResult resolved)) {
                    continue;
                }
                queue.add(resolved.getSelected());
                if (resolved.getSelected().getId() instanceof ModuleComponentIdentifier selected
                        && !(resolved
                                .getRequested() instanceof org.gradle.api.artifacts.component.ModuleComponentSelector requested
                                && selected.getVersion().equals(requested.getVersion()))) {
                    modules.add(selected.getGroup() + ":" + selected.getModule());
                }
            }
        }
        return modules;
    }

    /**
     * Adds the paths of a library's classes and resources. Root files and {@code META-INF} (except {@code META-INF/versions})
     * are left out: other libraries and the project itself use the same paths there
     * | 라이브러리의 클래스·리소스 경로를 담는다. 루트 파일과 {@code META-INF}({@code META-INF/versions} 제외)는 다른 라이브러리나 프로젝트도 같은 경로를 쓰므로 뺀다
     */
    private static void addLibraryEntries(File archive, Set<String> entries) {
        if (!archive.isFile()) {
            return;
        }
        try (var zip = new java.util.zip.ZipFile(archive)) {
            zip.stream().filter(entry -> !entry.isDirectory()).map(ZipEntry::getName)
                    .filter(name -> name.contains("/")
                            && (!name.startsWith("META-INF/") || name.startsWith("META-INF/versions/")))
                    .forEach(entries::add);
        } catch (IOException e) {
            throw new org.gradle.api.GradleException("Failed to read " + archive, e);
        }
    }

    /** Not a list of providers but a properties file, so it cannot be merged by line | 구현 목록이 아니라 properties 형식이라 줄 단위로 병합할 수 없는 파일 */
    static final String GROOVY_EXTENSION_MODULE = "org.codehaus.groovy.runtime.ExtensionModule";

    private static org.gradle.api.file.FileCollection mainOutput(Project project) {
        return project.getExtensions().getByType(org.gradle.api.tasks.SourceSetContainer.class).getByName("main")
                .getOutput();
    }

    /**
     * Registers a task merging the {@code META-INF/services} files of the project and its dependencies for the Fat JAR.
     * Libraries often provide the same service, and keeping only the first file would silently lose the other providers.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 프로젝트와 의존성의 {@code META-INF/services} 파일을 Fat JAR 용으로 병합하는 태스크를 등록합니다. 여러 라이브러리가 같은 서비스를
     * 구현하는 일이 흔한데, 첫 파일만 남기면 나머지 구현이 조용히 빠지기 때문입니다.
     *
     * @param project     The Gradle project instance | Gradle 프로젝트 객체
     * @param buildFatJar Whether this build makes the Fat JAR | Fat JAR 를 만드는 빌드인지
     * @return The task | 태스크
     */
    private static org.gradle.api.tasks.TaskProvider<org.gradle.api.Task> registerServiceFilesTask(Project project,
            org.gradle.api.provider.Provider<Boolean> buildFatJar) {
        var runtimeConfig = project.getConfigurations().getByName("runtimeClasspath");
        var ownOutput = mainOutput(project);
        var outputDir = project.getLayout().getBuildDirectory().dir("tmp/serviceFiles");
        var incoming = runtimeConfig.getIncoming();
        var artifacts = incoming.getArtifacts().getResolvedArtifacts();
        var archives = artifacts.map(results -> results.stream().map(ResolvedArtifactResult::getFile).toList());
        var localArchives = artifacts.map(results -> results.stream()
                .filter(artifact -> artifact.getId().getComponentIdentifier() instanceof ProjectComponentIdentifier)
                .map(ResolvedArtifactResult::getFile).toList());
        var changedArchives = artifacts.zip(incoming.getResolutionResult().getRootComponent(),
                (results, root) -> List.copyOf(filesResolvedToAnotherVersion(results, root)));
        return project.getTasks().register("mergeServiceFiles", task -> {
            task.setDescription("Merges META-INF/services files of bundled dependencies for the Fat JAR.");
            task.getInputs().files(runtimeConfig, ownOutput);
            task.getOutputs().dir(outputDir);
            task.onlyIf(t -> buildFatJar.get());
            task.doLast(t -> {
                List<File> sources = new ArrayList<>(ownOutput.getFiles());
                sources.addAll(archives.get());
                try {
                    mergeServiceFiles(sources, Set.copyOf(localArchives.get()), changedArchives.get(),
                            outputDir.get().getAsFile().toPath());
                } catch (IOException e) {
                    throw new org.gradle.api.GradleException("Failed to merge META-INF/services files", e);
                }
            });
        });
    }

    /**
     * Writes one file per service with the providers of every source.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 서비스마다 모든 출처의 구현을 모은 파일 하나를 씁니다.
     *
     * @param sources         Folders and archives in classpath order | 클래스패스 순서의 폴더·아카이브
     * @param localArchives   JARs of local projects, which may carry copies of libraries | 라이브러리 사본이 들어 있을 수 있는 로컬 프로젝트 JAR
     * @param changedArchives Libraries whose copies in local JARs are another version | 로컬 JAR 안의 사본과 버전이 다른 라이브러리
     * @param target          Output folder, emptied first | 출력 폴더 (먼저 비움)
     */
    static void mergeServiceFiles(List<File> sources, Set<File> localArchives, List<File> changedArchives,
            java.nio.file.Path target) throws IOException {
        Set<String> changedEntries = new HashSet<>();
        changedArchives.forEach(file -> addLibraryEntries(file, changedEntries));
        Set<String> changedPackages = new HashSet<>();
        changedEntries.forEach(entry -> changedPackages.add(entry.substring(0, entry.lastIndexOf('/'))));

        Map<String, List<String>> merged = new java.util.LinkedHashMap<>();
        for (File source : sources) {
            boolean local = localArchives.contains(source);
            for (Map.Entry<String, String> file : readServiceFiles(source).entrySet()) {
                List<String> lines = merged.get(file.getKey());
                boolean first = lines == null;
                if (first) {
                    merged.put(file.getKey(), lines = new ArrayList<>());
                } else if (file.getKey().equals(GROOVY_EXTENSION_MODULE)) {
                    continue; // 첫 파일만 (병합할 수 없는 형식)
                }
                for (String line : file.getValue().lines().toList()) {
                    String provider = line.replaceFirst("#.*", "").trim();
                    if (provider.isEmpty() || file.getKey().equals(GROOVY_EXTENSION_MODULE)) {
                        if (first) {
                            lines.add(line); // 머리말 주석은 첫 파일의 것만
                        }
                        continue;
                    }
                    String entry = provider.replace('.', '/') + ".class";
                    int slash = entry.lastIndexOf('/');
                    // 옛 버전 사본에만 있던 구현은 해석된 버전에서 없어진 것이므로 뺀다
                    boolean removed = local && slash > 0 && changedPackages.contains(entry.substring(0, slash))
                            && !changedEntries.contains(entry);
                    if (!removed && !lines.contains(provider)) {
                        lines.add(provider);
                    }
                }
            }
        }

        if (Files.isDirectory(target)) {
            try (var old = Files.list(target)) {
                for (java.nio.file.Path file : old.toList()) {
                    Files.delete(file);
                }
            }
        }
        Files.createDirectories(target);
        for (Map.Entry<String, List<String>> service : merged.entrySet()) {
            Files.write(target.resolve(service.getKey()), service.getValue()); // UTF-8
        }
    }

    /** Files directly under {@code META-INF/services} by name | {@code META-INF/services} 바로 아래 파일 (이름 → 내용) */
    private static Map<String, String> readServiceFiles(File source) throws IOException {
        Map<String, String> files = new java.util.TreeMap<>();
        String folder = "META-INF/services/";
        if (source.isDirectory()) {
            File[] found = new File(source, folder).listFiles(File::isFile);
            for (File file : found == null ? new File[0] : found) {
                files.put(file.getName(), Files.readString(file.toPath()));
            }
        } else if (source.isFile()) {
            try (var zip = new java.util.zip.ZipFile(source)) {
                for (ZipEntry entry : zip.stream().toList()) {
                    String name = entry.getName();
                    if (!entry.isDirectory() && name.startsWith(folder) && name.indexOf('/', folder.length()) < 0) {
                        try (var in = zip.getInputStream(entry)) {
                            files.put(name.substring(folder.length()),
                                    new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                        }
                    }
                }
            }
        }
        return files;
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
    private static org.gradle.api.tasks.TaskProvider<org.gradle.api.Task> registerDependencyNoticesTask(Project project,
            org.gradle.api.provider.Provider<Boolean> buildFatJar) {
        var runtimeConfig = project.getConfigurations().getByName("runtimeClasspath");
        var outputDir = project.getLayout().getBuildDirectory().dir("tmp/dependencyNotices");
        // Resolved lazily: name → archive for each bundled dependency | 지연 계산: 포함되는 의존성별 이름 → 아카이브
        var archives = runtimeConfig.getIncoming().getArtifacts().getResolvedArtifacts().map(results -> {
            Map<String, File> byName = new java.util.LinkedHashMap<>();
            for (ResolvedArtifactResult artifact : results) {
                ComponentIdentifier id = artifact.getId().getComponentIdentifier();
                String name;
                if (id instanceof ModuleComponentIdentifier mid) {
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
            task.onlyIf(t -> buildFatJar.get());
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

    /** The project of an identifier in this build, or null (a project of an included build) | 이 빌드의 프로젝트, 포함 빌드의 것이면 null */
    static Project localProject(Project project, ProjectComponentIdentifier id) {
        return project.getRootProject().getAllprojects().stream()
                .filter(candidate -> candidate.getBuildTreePath().equals(id.getBuildTreePath()))
                .findFirst().orElse(null);
    }
}
