# 변경 이력

[English](./CHANGELOG.md) | **한국어**

## [1.1.0] - 미배포

### 추가

- Maven Central 스냅샷: 버전이 `-SNAPSHOT` 으로 끝나면 `CentralPortal` 리포지토리가 Central Portal 의 스냅샷 저장소로 올립니다. 같은 버전을 다시 올릴 수 있고 서명이 필요 없습니다.
  이전에는 정식 배포 경로로 올려 포털이 거절했습니다.
- `ext.snapshotBranch`·`ext.releaseBranch`(선택): 스냅샷과 정식 버전을 각각 정한 브랜치에서만 원격 저장소에 올립니다. 정식 버전은 커밋하지 않은 변경이 있어도 올리지 않습니다.

### 변경

- 정식 버전이 `-SNAPSHOT` 에 의존하면 원격 저장소에 올리기 전에 멈춥니다.
- GitHub Packages 에 같은 스냅샷 버전이 있어도 건너뛰지 않고 다시 올립니다(정식 버전은 지금처럼 건너뜀).
- README 버전 동기화가 `-SNAPSHOT` 버전은 적지 않고 기존 번호를 둡니다.
- README 끝의 선택 의존성 안내를 이름·버전 표로 바꿨습니다. 이전에는 버전을 적은 `implementation` 줄이라, 그대로 붙여 넣으면 앱의 Spring 버전이 바뀌어
  기동하지 못할 수 있었습니다(예: Spring Boot 3.3·4.0 앱에 `spring-boot-autoconfigure:3.5.16`).

### 수정

- Javadoc 에서 `@apiNote`·`@implSpec`·`@implNote` 의 내용이 경고 없이 통째로 빠지던 문제. 이제 "API Note" 등의 제목으로 나옵니다.

## [1.0.2] - 2026-12-31

### 변경

- `configurePublishSigning`(`configureLibraryPublishing`·`configureCentralPortalRepository` 가 부름): 서명을 **Maven Central(`CentralPortal`)로 올릴 때만** 필수로 봅니다.
  GitHub Packages(`configureGitHubPackagesRepository`)로만 올릴 때는 서명 키가 없어도 배포됩니다(키가 있으면 서명도 함께 올라감).
- 루트에 `ext.enableSourceJar = false` 를 지정하면 Maven Central 배포가 아닌 한 소스 JAR 를 만들지 않습니다. 이전에는 `true` 만 따랐습니다.
- 소스 JAR 가 실제 배포 대상과 맞지 않으면 올리기 전에 멈춥니다: Central 로 올리는데 소스 JAR 가 없을 때, 또는 축약 이름·래퍼 태스크로
  비공개로 확인되지 않은 GitHub Packages 에 소스 JAR 를 올리려 할 때.
- Shadow 모드에서 의존성 해석·JAR 스캔이 실패하면 경고만 남기고 재배치가 빠진 JAR 를 만들던 것을 빌드 실패로 바꿨습니다.
- 동적 기능의 의존성을 추가할 수 없으면(configuration 이름 오타 등) 빌드가 실패합니다. 이전에는 경고만 남기고 그 의존성 없이 계속했습니다.

### 수정

- **배포 여부를 명령에 적은 태스크 이름으로만 판단**해, 축약 이름(`pMJPTOR`)이나 publish 에 의존하는 태스크(`release`)로 배포하면 의존성이
  합쳐진 Fat JAR 가 올라갔습니다. 이제 실제로 실행할 태스크를 보고 판단합니다.
- **소스 JAR**: `configureLibraryPublishing` 을 `configureGitHubPackagesRepository` 보다 먼저 부르면 "리포지토리 정보 부족"으로 빠졌고, Central
  로도 올라가는 `publish` 에서도 빠졌습니다.
- **Fat JAR** 에서 Fat JAR 를 만들지 않는 로컬 프로젝트의 의존성이 빠졌고, 로컬 프로젝트의 Fat JAR 에 든 옛 버전 라이브러리가 앱이 해석한
  버전 대신 들어갔습니다.
- **Shadow 모드**: 로컬 프로젝트의 의존성이 배포 JAR 와 POM 어디에도 없던 문제, `check`·`testArtifact` 가 재배치되지 않은 `-all.jar` 를 검증하던
  문제, 의존성과 앞 두 단계 패키지가 같으면(`com.acme`) 프로젝트 자신의 클래스까지 재배치하던 문제, `enableSourceJar` 가 문자열이면
  `ClassCastException` 이 나던 문제를 고쳤습니다.
- **`META-INF/services`**: Fat JAR 와 Shadow JAR 에 같은 서비스 파일이 여럿이면 첫 파일만 남아 다른 라이브러리의 구현이 빠졌습니다. 이제 병합하고,
  Shadow 에서는 재배치한 클래스 이름으로 바꿉니다(이전에는 원래 이름이 남아 `ServiceLoader` 가 찾지 못함).
- **Spring 등록 파일**(`spring.factories`, `aot.factories`, `*.imports`, `*.replacements`, `spring.handlers`·`schemas`·`tooling`·`components`,
  `spring-autoconfigure-metadata.properties`)도 Fat JAR 와 Shadow JAR 에서 병합합니다. 이전에는 첫 라이브러리의 파일만 남았습니다.
- Shadow 빌드에서도 로컬 프로젝트의 Fat JAR 에 든 옛 버전 대신 앱이 해석한 버전이 들어갑니다.
- Central Portal 업로드가 응답 없는 서버를 끝없이 기다렸습니다. 이제 10분으로 제한합니다.
- **Shadow 배포 POM**: `api platform(...)` 이 일반 의존성으로, BOM 이 버전을 정하는 의존성이 버전 없이 들어갔습니다. 이제 `dependencyManagement` 와
  해석된 버전으로 쓰고, 로컬 프로젝트는 그 프로젝트가 배포하는 artifactId 로 씁니다.
- **GitHub Packages 스마트 배포**가 루트의 `REPO_BASE_URL` 대신 실제로 올릴 리포지토리를 확인합니다. `mavenJava` Publication 을 `configureProject`
  가 만드는 프로젝트에서는 중복 확인이 걸리지 않던 문제도 고쳤습니다.
- `updateVersionInFile`: 버전과 날짜 사이가 공백뿐인 템플릿이면 실행할 때마다 날짜가 덧붙었습니다.
- README 동기화가 Kotlin DSL(`id("…") version`, `implementation("…")`)과 `runtimeOnly`·`testImplementation` 등을 바꾸지 않았고, `compileOnly`
  의존성이 모두 없어져도 안내 내용이 남았습니다.
- 동적 기능: 활성·비활성 기능이 같은 소스를 쓰면 꺼졌고, 같은 의존성을 두 configuration 에 넣으면 하나만 남았으며, `activeFeatures` 가 `Set` 이
  아니면 아티팩트 접미사가 빠졌습니다.
- `javaVersion`·`releaseCompatibility`·`baselineJavaVersion` 에 문자열·숫자도 쓸 수 있습니다. 이전에는 조용히 무시하고 실행 중인 JDK 버전으로 빌드했습니다.
- `copyDependencies` 가 `antlr`·`org.jetbrains.kotlinx` 등 접두어만 같은 그룹을 빠뜨렸습니다. Gradle 에 들어 있는 라이브러리(Kotlin·Groovy 포함)는 이제
  Gradle 플러그인 프로젝트에서만 뺍니다.
- 서브프로젝트의 배포 ZIP(`distZip`)에 라이선스 파일이 빠졌고, `updateNoticeFileWithActiveFeatures` 가 만든 NOTICE 가 `clean` 과 함께 실행하면
  지워졌습니다.
- `LibrariesPublisher` 가 `5.6.15.Final`·`5.0.0.RELEASE`·`33.0.0-jre` 같은 버전을 읽지 못해 프로젝트 버전으로 등록했습니다.
- **로컬 빌드의 Fat JAR**(배포가 아닌 빌드에서 `jar` 가 의존성을 합칠 때)에 `Multi-Release: true` 가 빠져, 합친 Multi-Release JAR 의 버전별 클래스가 쓰이지 않았습니다.
  예: jsch 의 Java 15 이상용 EdDSA 구현이 무시돼 composite build(`includeBuild`)로 s2-kit 을 쓰는 앱에서 ed25519 키 SFTP 로그인이 실패했습니다. 이제 Fat JAR 매니페스트에 넣습니다(배포 JAR 는 그대로).

## [1.0.1] - 2026-11-21

### ⚠️ 동작 변경

- **`updateServletImports(project, javaSourceRoot, JavaVersion)` → `updateServletImports(project, javaSourceRoot, boolean toJakarta)`.**
  "Java 11 이상이면 jakarta"라는 기준이 틀려(Java 17 의 javax 프로젝트 등) import 를 잘못 바꿀 수 있었습니다. 이제 방향을 호출하는 쪽이
  정합니다. `import static`도 바꾸고, 코드 안의 전체 이름 참조와 주석·문자열은 건드리지 않습니다.
- **GitHub Packages 스마트 배포**(`MavenPublishStrategy`)가 아티팩트 존재 여부를 확인하지 못하면(200·404 가 아닌 응답, 네트워크 오류)
  배포를 중단하고 원인을 알립니다. 이전에는 "없음"으로 보고 배포를 시도해 409 Conflict 등으로 실패하거나 원인이 가려졌습니다.
  `GitHubPackagesClient.checkArtifactExists`는 그대로입니다.

### 수정

- **패키지 재배치**가 `implementation` 의존성과 앞 두 단계가 같은 `api` 의존성 패키지(예: `org.apache` 아래 `org.apache.commons.lang3`)까지
  옮겨, 공개 API 의 api 클래스 참조가 바뀌어 사용하는 쪽에서 깨졌습니다. 이제 api 패키지는 재배치에서 제외합니다.
- **Shadow 배포 모드**가 `from(components.java)` Publication(`configureLibraryPublishing` 포함)에서 `Cannot publish module metadata`로
  실패했습니다(sources·javadoc jar 가 있을 때). 이제 그 Publication 은 Gradle Module Metadata 를 만들지 않고 POM(api 만 compile)으로 배포합니다.
  아티팩트를 바꾸지 못하던 `from components.java` 금지 검사(실제로는 동작하지 않던 코드)는 지웠습니다.
- `shadedPackagePrefix`와 Shadow 플러그인을 쓰면서 `maven-publish`가 없는 프로젝트가 설정 단계에서 실패했습니다(`PublishingExtension` 없음).
- GitHub Packages 스마트 배포가 존재 확인 경로를 Publication 이 아닌 프로젝트의 groupId 로 만들었습니다.
- `artifactTestClassNames`에 단순 이름이 같은 클래스(`a.Smoke`, `b.Smoke`)가 있으면 같은 이름의 태스크를 두 번 등록하다 실패했습니다.
  겹칠 때만 전체 이름으로 태스크를 만듭니다(`testArtifact_a_Smoke`).
- `REPO_BASE_URL`·`GITHUB_TOKEN`·`centralUsername`·`centralPassword`·`JAVA_SRC_ROOT`가 문자열이 아닌 값이면 `ClassCastException`이 났습니다.
- 이 플러그인 자체의 Central Portal 배포도 인증 정보의 따옴표를 지웁니다(`S2BuildUtils`와 동일).
- **패키지 재배치**가 한 단계짜리 패키지(예: `org`)의 의존성이면 하위 패키지 전체를 옮겨 JDK 의 `org.w3c`·`org.xml` 참조까지 바꿨습니다.
  이제 그 패키지에 바로 있는 클래스만 옮깁니다.
- UTF-8 강제가 javac fork JVM 인자를 `-Dfile.encoding=UTF-8` 하나로 덮어썼습니다. 이제 기존 인자를 두고 없을 때만 더합니다.
- 의존성: Shadow 플러그인 9.6.1, Gradle Wrapper 9.9.1.
- **`S2TestLauncher`(`testArtifact`)**가 Gradle API 없는 클래스패스에서 `NoClassDefFoundError: org/gradle/api/JavaVersion`으로
  바로 실패했습니다(내부에서 `S2BuildUtils`를 불러옴). 이제 JDK 만 씁니다.
- **`LibrariesPublisher`**가 스캔 확장자와 관계없이 모든 파일을 `.jar`로 등록했습니다. 이제 파일의 실제 확장자로 등록합니다.
  JDK 업데이트 번호가 붙은 버전(`1.8.0_422`, `1.8.0_422+8`)도 문서대로 버전으로 인식합니다.
- **Central Portal 업로드**에 연결 시간 제한(60초)을 둡니다.
- **README 예시**의 `import`가 `plugins {}` 뒤에 있어 그대로 쓰면 Kotlin DSL 컴파일 오류가 났습니다. 맨 위로 옮겼습니다.
- `S2BuildUtils` Javadoc 의 `configureProject` 실행 순서(없는 `copyDependencies` 단계)와 README 동기화 설명을 실제 동작에 맞췄습니다.

## [1.0.0] - 2026-10-27

첫 안정 버전입니다. 이후 API 를 고정하고, 오류 수정과 Gradle 새 버전 대응만 합니다.

### ⚠️ 동작 변경

- **`configureJavaCompatibility`가 `--release`로 컴파일합니다.** `releaseCompatibility`가 툴체인보다 낮으면(예: JDK 21 로 Java 17
  바이트코드) `List.getFirst()` 같은 새 JDK API 호출이 컴파일 오류가 됩니다. 이전에는 `-source`/`-target`만 지정해 이런 호출이
  컴파일되고 이전 버전 런타임에서야 실패했습니다.
- **Central Portal 배포가 성공으로 보이지 않고 실패합니다**: 인증 정보가 없을 때, 아티팩트나 서명(`.asc`)이 없을 때, 업로드가 거부될 때.
  이전에는 인증 정보가 없으면 경고만 남겼고, 서명 없는 파일은 조용히 빠졌으며, 이 플러그인 자체 배포에서는 업로드 거부도 출력만 했습니다.
- **Central 번들은 Publication 의 아티팩트**(`artifactId-version[-classifier].ext`)**와 POM 만 담습니다.** 이전에는 이름에 버전이
  들어간 `build/libs`의 모든 파일을 골랐습니다.
- **Javadoc 은 public·protected 멤버만 담습니다**(`-private` 제거). 제목은 "S2Util API Documentation" 대신 프로젝트 이름과 버전입니다.
- **`BuildVariantsTask` 삭제** (여러 변형을 빌드하지 않게 된 뒤 사용처 없음).

### 수정

- **Gradle 10 대응:** `excludedSources`, `activeFeatures`, `skipPackaging`, `shadedPackagePrefix`, `buildFatJar`,
  `artifactTestClassNames` 설정을 `Project.hasProperty`/`property`로 읽어 부모 프로젝트에서 암묵적으로 찾았습니다(비권장, Gradle 10
  에서 오류). 이제 자기 프로젝트의 extra 속성 → 루트 프로젝트의 extra 속성 → Gradle 속성(`gradle.properties`, `-P`) 순으로 읽습니다.
- **테스트·실행 인코딩:** `-Dsun.jnu.encoding=UTF-8`(`configureTestDefaults`)과 애플리케이션 실행 태스크의 `-Dfile.encoding=UTF-8`이
  `getJvmArgs()`가 돌려주는 사본에 추가되어 실제 JVM 에 전달되지 않았습니다. 이제 `jvmArgs(...)`와 `defaultCharacterEncoding`을 쓰며,
  `application` 플러그인을 나중에 적용해도 실행 태스크에 반영됩니다.
- **소스 토글이 덮어쓰지 않습니다:** 기능을 켜고 끌 때 `.java` ↔ `.java.txt` 이름 바꾸기 결과를 확인하지 않았고, 리눅스에서는 대상 파일을
  덮어써 수정한 `X.java`가 오래된 `X.java.txt`로 바뀔 수 있었습니다. 이제 둘 다 있으면 바꾸지 않고 경고합니다.
- **README 동기화**는 내용이 바뀐 경우에만 파일을 씁니다.
- **서명**을 `publishToMavenLocal`에는 요구하지 않습니다.
- **`S2TestLauncher`**가 JUnit Platform 1.10 / 6.x 에서 콘솔 런처의 `execute` 하위 명령을 씁니다.
- **`GitHubPackagesClient`**가 빈 `Authorization` 헤더를 보내지 않고, 비권장 `new URL(String)`을 쓰지 않습니다.
- 디버그 출력("[패키징 디버그] ...")을 debug 로그 수준으로 옮겼습니다.
