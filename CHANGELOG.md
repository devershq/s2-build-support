# Changelog

**English** | [한국어](./CHANGELOG.ko.md)

## [1.1.0] - Unreleased

### Added

- Maven Central snapshots: when the version ends in `-SNAPSHOT`, the `CentralPortal` repository uploads to the snapshot repository of the Central Portal. The same version can be published again and needs no signature.
  Snapshots used to go through the release upload, which the portal refuses.
- `ext.snapshotBranch` and `ext.releaseBranch` (optional): snapshots and releases are published to a remote repository only from the given branch. A release is not published with uncommitted changes either.

### Changed

- A release that depends on a `-SNAPSHOT` version stops before anything is uploaded to a remote repository.
- On GitHub Packages a snapshot is uploaded again even if the same version is already there (releases are still skipped).
- The README version sync leaves the existing number in place instead of writing a `-SNAPSHOT` version.
- The guide to optional dependencies at the end of a README is now a table of names and versions. It used to be `implementation` lines with a version, and pasting them
  could change the application's Spring version and keep it from starting (for example `spring-boot-autoconfigure:3.5.16` in a Spring Boot 3.3 or 4.0 application).

### Fixed

- Javadoc silently dropped the whole text of `@apiNote`, `@implSpec` and `@implNote`. They now appear under "API Note" and so on.

## [1.0.2] - 2026-12-31

### Changed

- `configurePublishSigning` (called by `configureLibraryPublishing` and `configureCentralPortalRepository`) now requires signing **only when publishing to Maven Central (`CentralPortal`)**.
  Publishing only to GitHub Packages (`configureGitHubPackagesRepository`) works without a signing key (artifacts are still signed when a key is configured).
- `ext.enableSourceJar = false` on the root project now leaves the sources JAR out, except when publishing to Maven Central. Only `true` was honored before.
- A publish stops before uploading when the sources JAR does not fit the real target: Central without a sources JAR, or an abbreviated or
  wrapper task about to send sources to a GitHub Packages repository not known to be private.
- In Shadow mode a failure to resolve or scan dependencies now fails the build. It used to log a warning and make a JAR without relocation.
- A dynamic feature dependency that cannot be added (such as a misspelled configuration) fails the build. It used to log a warning and go on without it.

### Fixed

- **Publishing was detected only from the task names typed on the command line**, so an abbreviated name (`pMJPTOR`) or a task depending on a
  publish task (`release`) shipped the Fat JAR with all dependencies merged. The tasks that will really run now decide.
- **Sources JAR**: it was left out for "missing repository information" when `configureLibraryPublishing` ran before
  `configureGitHubPackagesRepository`, and for a bare `publish` that also goes to Central.
- **The Fat JAR** lacked the dependencies of local projects that do not build a Fat JAR themselves, and took the older library copy inside a
  local project's Fat JAR instead of the version the app resolved.
- **Shadow mode**: dependencies of local projects were in neither the published JAR nor the POM; `check` and `testArtifact` verified an
  `-all.jar` without relocation; the project's own classes were relocated when a dependency shared their first two package segments
  (`com.acme`); a text `enableSourceJar` threw `ClassCastException`.
- **`META-INF/services`**: when several files declared the same service, the Fat JAR and the Shadow JAR kept only the first and lost the providers of the
  other libraries. The files are now merged, and in Shadow mode they name the relocated classes (the original names stayed, so `ServiceLoader` failed).
- **Spring registration files** (`spring.factories`, `aot.factories`, `*.imports`, `*.replacements`, `spring.handlers`, `schemas`, `tooling`, `components`,
  `spring-autoconfigure-metadata.properties`) are merged in the Fat JAR and the Shadow JAR as well. Only the first library's file was kept before.
- A Shadow build, too, now takes the version the app resolved instead of the older copy inside a local project's Fat JAR.
- The Central Portal upload waited forever for a server that does not respond. It is now limited to 10 minutes.
- **Shadow publishing POM**: `api platform(...)` was written as an ordinary dependency and BOM-managed dependencies had no version. They now go to
  `dependencyManagement` and get the resolved version; a local project is written with the artifactId it publishes.
- **GitHub Packages smart publishing** asks the repository it will really publish to, not the root project's `REPO_BASE_URL`. The duplicate check
  was also missing in projects whose `mavenJava` publication is created by `configureProject`.
- `updateVersionInFile`: a template with only a blank between version and date got another date appended on every run.
- README sync skipped the Kotlin DSL (`id("…") version`, `implementation("…")`) and `runtimeOnly`, `testImplementation` and the like, and kept the
  dependency guide after the last `compileOnly` dependency was removed.
- Dynamic features: a source shared by an active and an inactive feature was disabled, a dependency listed for two configurations went to only one,
  and the artifact suffix was missing unless `activeFeatures` was a `Set`.
- `javaVersion`, `releaseCompatibility` and `baselineJavaVersion` also accept text and numbers. These were silently ignored in favor of the running JDK.
- `copyDependencies` dropped groups that merely share a prefix, such as `antlr` and `org.jetbrains.kotlinx`. Libraries shipped with Gradle (Kotlin and
  Groovy included) are now left out only in Gradle plugin projects.
- A subproject's distribution ZIP (`distZip`) lacked its license files, and the NOTICE made by `updateNoticeFileWithActiveFeatures` was deleted when
  `clean` ran in the same build.
- `LibrariesPublisher` could not read versions such as `5.6.15.Final`, `5.0.0.RELEASE` and `33.0.0-jre` and used the project version instead.
- **The local-build Fat JAR** (when a non-publishing build merges dependencies into `jar`) lacked `Multi-Release: true`, so the version-specific classes of merged Multi-Release JARs were ignored.
  For example jsch's EdDSA implementation for Java 15+ was skipped and ed25519 SFTP logins failed in apps using s2-kit through a composite build (`includeBuild`). The Fat JAR manifest now has it (published JARs are unchanged).

## [1.0.1] - 2026-11-21

### ⚠️ Changes in behavior

- **`updateServletImports(project, javaSourceRoot, JavaVersion)` → `updateServletImports(project, javaSourceRoot, boolean toJakarta)`.**
  Its rule "Java 11 or later means jakarta" was wrong (a javax project on Java 17, for example), so it could rewrite
  imports incorrectly. The caller now gives the direction. `import static` lines change too; fully qualified names in
  code, comments and strings are left alone.
- **GitHub Packages smart publishing** (`MavenPublishStrategy`) stops the publish and reports why when it cannot check
  whether an artifact exists (a response other than 200/404, or a network error). Before, it took that as "missing" and
  tried to publish, failing with 409 Conflict or hiding the cause. `GitHubPackagesClient.checkArtifactExists` is unchanged.

### Fixed

- **Package relocation** also moved the packages of `api` dependencies sharing the first two segments with an
  `implementation` dependency (for example `org.apache.commons.lang3` under `org.apache`), so the api classes in the
  public API were renamed and broke consumers. Api packages are now excluded from relocation.
- **Shadow publishing mode** failed with `Cannot publish module metadata` for a `from(components.java)` publication
  (including `configureLibraryPublishing`) when sources/javadoc JARs exist. That publication now ships no Gradle Module
  Metadata, only the POM (api dependencies as compile). The check forbidding `from components.java`, which never actually ran, is removed.
- A project with `shadedPackagePrefix` and the Shadow plugin but without `maven-publish` failed at configuration
  (no `PublishingExtension`).
- GitHub Packages smart publishing built the existence-check path from the project's groupId instead of the publication's.
- `artifactTestClassNames` with classes sharing a simple name (`a.Smoke`, `b.Smoke`) failed by registering the same
  task twice. Only when names collide, the task takes the full name (`testArtifact_a_Smoke`).
- `REPO_BASE_URL`, `GITHUB_TOKEN`, `centralUsername`, `centralPassword` and `JAVA_SRC_ROOT` threw `ClassCastException`
  when not a string.
- This plugin's own Central Portal publishing strips quotes from the credentials too (as `S2BuildUtils` does).
- **Package relocation** of a dependency in a single-segment package (such as `org`) moved every subpackage too, including
  JDK references such as `org.w3c` and `org.xml`. Only the classes directly in that package are moved now.
- UTF-8 enforcement replaced the javac fork JVM arguments with `-Dfile.encoding=UTF-8` alone. It now keeps them and adds it only when missing.
- Dependencies: Shadow plugin 9.6.1, Gradle Wrapper 9.9.1.
- **`S2TestLauncher` (`testArtifact`)** failed at once with `NoClassDefFoundError: org/gradle/api/JavaVersion` on a
  classpath without the Gradle API (it loaded `S2BuildUtils`). It now uses only the JDK.
- **`LibrariesPublisher`** registered every file as `.jar` whatever the scanned extension. It now keeps the file's real
  extension, and recognizes versions with a JDK update number (`1.8.0_422`, `1.8.0_422+8`) as documented.
- **Central Portal upload** has a connect timeout (60 seconds).
- **README example** had its `import` after `plugins {}`, which does not compile in the Kotlin DSL. It is now at the top.
- `S2BuildUtils` Javadoc: the `configureProject` steps (a `copyDependencies` step it never ran) and the README sync description now match the code.

## [1.0.0] - 2026-10-27

The first stable release. The API is fixed from here; later releases only fix bugs and keep up with new Gradle versions.

### ⚠️ Changes in behavior

- **`configureJavaCompatibility` compiles with `--release`.** When `releaseCompatibility` is older than the toolchain
  (for example JDK 21 building Java 17 bytecode), a call to a newer JDK API such as `List.getFirst()` is now a compile
  error. Before, only `-source`/`-target` were set, so such a call compiled and failed on the older runtime.
- **Central Portal publishing fails instead of looking successful** when the credentials are missing, an artifact or
  its signature (`.asc`) is missing, or the upload is rejected. Before, missing credentials only printed a warning, a
  file without a signature was silently left out, and (for this plugin's own publishing) a rejected upload was only
  printed.
- **The Central bundle holds exactly the publication's artifacts** (`artifactId-version[-classifier].ext`) and its POM,
  instead of every file in `build/libs` whose name contains the version.
- **Javadoc lists public and protected members only** (`-private` removed) and is titled with the project name and
  version instead of "S2Util API Documentation".
- **Removed `BuildVariantsTask`** (unused since builds stopped producing several variants).

### Fixed

- **Gradle 10:** settings such as `excludedSources`, `activeFeatures`, `skipPackaging`, `shadedPackagePrefix`,
  `buildFatJar` and `artifactTestClassNames` were read with `Project.hasProperty`/`property`, which looks them up in
  parent projects implicitly (deprecated, an error in Gradle 10). They are now read from the project's own extra
  properties, then the root project's, then Gradle properties (`gradle.properties`, `-P`).
- **Test and run encoding:** `-Dsun.jnu.encoding=UTF-8` (`configureTestDefaults`) and `-Dfile.encoding=UTF-8` for
  application run tasks never reached the JVM, because they were added to the copy `getJvmArgs()` returns. They now use
  `jvmArgs(...)` and `defaultCharacterEncoding`, and run tasks are covered even when the `application` plugin is
  applied later.
- **Source toggle never overwrites:** switching a feature renamed `.java` ↔ `.java.txt` without checking; on Linux the
  rename replaced an existing file, so an edited `X.java` could be overwritten by a stale `X.java.txt`. Now nothing is
  renamed when both exist, with a warning.
- **README sync** writes a file only when its content changed.
- **Signing** is no longer required for `publishToMavenLocal`.
- **`S2TestLauncher`** uses the `execute` subcommand of JUnit's console launcher from JUnit Platform 1.10 / 6.x.
- **`GitHubPackagesClient`** sends no empty `Authorization` header and no longer uses the deprecated `new URL(String)`.
- Debug output ("[Packaging Debug] ...") moved to the debug log level.
