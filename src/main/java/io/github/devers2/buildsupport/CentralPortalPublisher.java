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

import static io.github.devers2.buildsupport.S2BuildUtils.bundleWithSignature;
import static io.github.devers2.buildsupport.S2BuildUtils.error;
import static io.github.devers2.buildsupport.S2BuildUtils.info;
import static io.github.devers2.buildsupport.S2BuildUtils.isKorean;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.gradle.api.Project;
import org.gradle.api.publish.maven.MavenPublication;

/**
 * Uploads a signed ZIP bundle to the Maven Central Portal. Keep in step with the inline copy in {@code build.gradle.kts}.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * 서명한 ZIP 번들을 Maven Central Portal 에 올립니다. {@code build.gradle.kts} 의 인라인 구현과 서로 맞춰 둡니다.
 */
final class CentralPortalPublisher {

    private CentralPortalPublisher() {}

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

    /** 스냅샷 저장소는 보통의 Maven 저장소라 Gradle 이 그대로 올린다 (번들·서명·승인 없음) */
    private static void configureSnapshotUpload(Project project, org.gradle.api.publish.maven.tasks.PublishToMavenRepository task) {
        task.doFirst(t -> {
            var credentials = task.getRepository().getCredentials();
            if (credentials.getUsername() == null || credentials.getUsername().isBlank()
                    || credentials.getPassword() == null || credentials.getPassword().isBlank()) {
                throw new org.gradle.api.GradleException(isKorean()
                        ? "❌ [중앙 포털] 인증 정보(centralUsername, centralPassword)가 없어 스냅샷을 올리지 못했습니다."
                        : "❌ [Central Portal] No credentials (centralUsername, centralPassword); the snapshot was not uploaded.");
            }
            info(project, "📤 [중앙 포털] 스냅샷을 올립니다: " + task.getPublication().getArtifactId() + " " + task.getPublication().getVersion()
                    + " (401·403 으로 거절되면 사용자 토큰과, 포털의 네임스페이스 메뉴에서 'Enable SNAPSHOTs' 를 켰는지 확인하세요)",
                    "📤 [Central Portal] Uploading the snapshot " + task.getPublication().getArtifactId() + " " + task.getPublication().getVersion()
                            + " (if refused with 401 or 403, check the user token and that 'Enable SNAPSHOTs' is on for the namespace in the portal)");
        });
    }

    /** {@link S2BuildUtils#configureCentralPortalPublishing(Project)} 구현 */
    static void configureCentralPortalPublishing(Project project) {
        project.afterEvaluate(p -> {
            p.getTasks().withType(org.gradle.api.publish.maven.tasks.PublishToMavenRepository.class)
                    .configureEach(task -> {
                        // CentralPortal 리포지토리로 배포하는 태스크인지 확인
                        if (task.getRepository() != null && "CentralPortal".equals(task.getRepository().getName())) {
                            if (PublishRules.isSnapshot(p.getVersion())) {
                                configureSnapshotUpload(project, task);
                                return;
                            }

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

                                        // 시간 제한은 build.gradle.kts 인라인 구현과 같게. connectTimeout 은 연결까지만 적용되므로
                                        // 응답을 기다리는 시간은 요청의 timeout 으로 제한한다 (없으면 응답 없는 서버에서 무한 대기)
                                        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                                                .connectTimeout(java.time.Duration.ofSeconds(60))
                                                .build();

                                        String auth = Base64.getEncoder().encodeToString(
                                                (username + ":" + password).getBytes(StandardCharsets.UTF_8));

                                        HttpRequest request = HttpRequest.newBuilder()
                                                .uri(URI.create(centralUploadUrl))
                                                .timeout(java.time.Duration.ofMinutes(10))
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
