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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Merges files that every library ships under the same path and that must all take effect in one JAR: service files
 * ({@code META-INF/services}) and the registration files of Spring. Keeping only the first file would silently lose the
 * entries of the other libraries.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * 라이브러리마다 같은 경로로 들어 있고 한 JAR 에서 모두 효력이 있어야 하는 파일을 병합합니다: 서비스 파일({@code META-INF/services})과
 * Spring 의 등록 파일. 첫 파일만 남기면 다른 라이브러리의 항목이 조용히 빠집니다.
 */
final class RegistrationFiles {

    /** Not a list of providers but a properties file, so it cannot be merged by line | 구현 목록이 아니라 properties 형식이라 줄 단위로 병합할 수 없는 파일 */
    static final String GROOVY_EXTENSION_MODULE = "META-INF/services/org.codehaus.groovy.runtime.ExtensionModule";

    static final List<String> SPRING_PATTERNS = List.of("META-INF/spring/*.imports", "META-INF/spring/*.replacements",
            "META-INF/spring/aot.factories", "META-INF/spring.factories", "META-INF/spring.components",
            "META-INF/spring.handlers", "META-INF/spring.schemas", "META-INF/spring.tooling",
            "META-INF/spring-autoconfigure-metadata.properties");

    static final List<String> PATTERNS = java.util.stream.Stream
            .concat(java.util.stream.Stream.of("META-INF/services/*"), SPRING_PATTERNS.stream()).toList();

    /** How the entries of a file are combined | 파일 항목을 합치는 방법 */
    private enum Kind {
        /** One class name per line | 한 줄에 클래스 이름 하나 */
        LINES,
        /** Properties whose values are comma-separated lists; lists of the same key are joined | 값이 쉼표 목록인 properties. 같은 키는 목록을 이음 */
        LISTS,
        /** Properties; the first value of a key is kept | properties. 같은 키는 첫 값을 유지 */
        VALUES,
        /** The first file is kept | 첫 파일만 유지 */
        FIRST
    }

    private static final class Merged {
        private final Map<String, Set<String>> entries = new LinkedHashMap<>();
        private byte[] original;
        private boolean changed;
    }

    private final Map<String, Merged> files = new LinkedHashMap<>();

    /** The kind of a path, or null when the file is not merged | 경로의 병합 방법, 병합 대상이 아니면 null */
    private static Kind kind(String path) {
        if (path.equals(GROOVY_EXTENSION_MODULE)) {
            return Kind.FIRST;
        }
        if (path.matches("META-INF/services/[^/]+|META-INF/spring/[^/]+\\.imports")) {
            return Kind.LINES;
        }
        if (Set.of("META-INF/spring.factories", "META-INF/spring/aot.factories", "META-INF/spring.components")
                .contains(path)) {
            return Kind.LISTS;
        }
        return path.matches("META-INF/spring\\.(handlers|schemas|tooling)|META-INF/spring/[^/]+\\.replacements"
                + "|META-INF/spring-autoconfigure-metadata\\.properties") ? Kind.VALUES : null;
    }

    static boolean isMerged(String path) {
        return kind(path) != null;
    }

    /**
     * Adds one file; earlier files come first in the result.
     * <p>
     * <b>[한국어 설명]</b>
     * </p>
     * 파일 하나를 더합니다. 먼저 더한 파일의 항목이 결과에서도 앞에 옵니다.
     *
     * @param path    Path in the archive | 아카이브 안의 경로
     * @param content File content | 파일 내용
     * @param dropped Whether a class name must be left out | 빼야 할 클래스 이름인지
     * @param rename  New name of a class or path (relocation) | 클래스·경로의 새 이름 (재배치)
     */
    void add(String path, byte[] content, Predicate<String> dropped, UnaryOperator<String> rename) throws IOException {
        Kind kind = kind(path);
        Merged merged = files.get(path);
        if (merged == null) {
            files.put(path, merged = new Merged());
            merged.original = content;
        } else if (kind == Kind.FIRST) {
            return;
        } else {
            merged.changed = true;
        }
        for (Map.Entry<String, List<String>> entry : read(kind, content).entrySet()) {
            String key = rename.apply(entry.getKey());
            merged.changed |= !key.equals(entry.getKey());
            if (kind == Kind.VALUES && merged.entries.containsKey(key)) {
                continue;
            }
            Set<String> values = merged.entries.computeIfAbsent(key, k -> new LinkedHashSet<>());
            for (String value : entry.getValue()) {
                if (kind != Kind.VALUES && dropped.test(value)) {
                    merged.changed = true;
                    continue;
                }
                String renamed = rename.apply(value);
                merged.changed |= !renamed.equals(value);
                values.add(renamed);
            }
        }
    }

    /** Merged files by path; a file from one source is unchanged | 경로별 병합 결과. 출처가 하나면 원본 그대로 */
    Map<String, byte[]> results() throws IOException {
        Map<String, byte[]> results = new LinkedHashMap<>();
        for (Map.Entry<String, Merged> file : files.entrySet()) {
            Merged merged = file.getValue();
            results.put(file.getKey(), merged.changed ? write(kind(file.getKey()), merged.entries) : merged.original);
        }
        return results;
    }

    /** Lines use the empty key | 줄 목록은 빈 키 하나에 담는다 */
    private static Map<String, List<String>> read(Kind kind, byte[] content) throws IOException {
        Map<String, List<String>> entries = new LinkedHashMap<>();
        if (kind == Kind.LINES) {
            entries.put("", new String(content, StandardCharsets.UTF_8).lines()
                    .map(line -> line.replaceFirst("#.*", "").trim()).filter(line -> !line.isEmpty()).toList());
        } else if (kind != Kind.FIRST) {
            // Properties 는 순서를 잃으므로 읽는 순서대로 받아 둔다
            new Properties() {
                private static final long serialVersionUID = 1L;

                @Override
                public synchronized Object put(Object key, Object value) {
                    String text = value.toString();
                    List<String> values = new ArrayList<>();
                    if (kind == Kind.VALUES) {
                        values.add(text);
                    } else {
                        for (String item : text.split(",")) {
                            if (!item.isBlank()) {
                                values.add(item.trim());
                            }
                        }
                    }
                    entries.put(key.toString(), values);
                    return null;
                }
            }.load(new ByteArrayInputStream(content));
        }
        return entries;
    }

    private static byte[] write(Kind kind, Map<String, Set<String>> entries) throws IOException {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Set<String>> entry : entries.entrySet()) {
            if (kind == Kind.LINES) {
                entry.getValue().forEach(value -> text.append(value).append('\n'));
                continue;
            }
            // 이스케이프는 Properties 에 맡기고, 함께 쓰는 날짜 주석은 뺀다 (빌드할 때마다 달라짐)
            Properties line = new Properties();
            line.setProperty(entry.getKey(), String.join(",", entry.getValue()));
            var out = new ByteArrayOutputStream();
            line.store(out, null);
            out.toString(StandardCharsets.ISO_8859_1).lines().filter(l -> !l.startsWith("#"))
                    .forEach(l -> text.append(l).append('\n'));
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }
}
