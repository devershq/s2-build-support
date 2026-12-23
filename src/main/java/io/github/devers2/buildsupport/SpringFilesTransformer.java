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

import java.io.IOException;
import java.util.GregorianCalendar;
import java.util.Map;
import java.util.Set;

import org.apache.tools.zip.ZipEntry;
import org.apache.tools.zip.ZipOutputStream;
import org.gradle.api.file.FileTreeElement;

import com.github.jengelman.gradle.plugins.shadow.relocation.RelocateClassContext;
import com.github.jengelman.gradle.plugins.shadow.relocation.RelocatePathContext;
import com.github.jengelman.gradle.plugins.shadow.relocation.Relocator;
import com.github.jengelman.gradle.plugins.shadow.transformers.CacheableTransformer;
import com.github.jengelman.gradle.plugins.shadow.transformers.ResourceTransformer;
import com.github.jengelman.gradle.plugins.shadow.transformers.TransformerContext;

/**
 * Merges the registration files of Spring in the Shadow JAR and writes the relocated class names into them.
 *
 * <p>
 * <b>[한국어 설명]</b>
 * </p>
 * Shadow JAR 에서 Spring 의 등록 파일을 병합하고 재배치한 클래스 이름으로 바꿉니다.
 */
@CacheableTransformer
class SpringFilesTransformer implements ResourceTransformer {

    // 태스크 설정에 담겨 configuration cache 로 직렬화되므로, 상태는 실행할 때 만든다
    private transient RegistrationFiles files;

    @Override
    public boolean canTransformResource(FileTreeElement element) {
        String path = element.getRelativePath().getPathString();
        return path.startsWith("META-INF/spring") && RegistrationFiles.isMerged(path);
    }

    @Override
    public void transform(TransformerContext context) throws IOException {
        if (files == null) {
            files = new RegistrationFiles();
        }
        Set<Relocator> relocators = context.getRelocators();
        files.add(context.getPath(), context.getInputStream().readAllBytes(), name -> false,
                name -> relocate(name, relocators));
    }

    private static String relocate(String name, Set<Relocator> relocators) {
        for (Relocator relocator : relocators) {
            if (name.contains("/") ? relocator.canRelocatePath(name) : relocator.canRelocateClass(name)) {
                return name.contains("/") ? relocator.relocatePath(new RelocatePathContext(name))
                        : relocator.relocateClass(new RelocateClassContext(name));
            }
        }
        return name;
    }

    @Override
    public boolean hasTransformedResource() {
        return files != null;
    }

    @Override
    public void modifyOutputStream(ZipOutputStream out, boolean preserveFileTimestamps) throws IOException {
        for (Map.Entry<String, byte[]> file : files.results().entrySet()) {
            ZipEntry entry = new ZipEntry(file.getKey());
            if (!preserveFileTimestamps) {
                // Gradle 이 재현 가능한 아카이브에 쓰는 고정 시각
                entry.setTime(new GregorianCalendar(1980, java.util.Calendar.FEBRUARY, 1, 0, 0, 0).getTimeInMillis());
            }
            out.putNextEntry(entry);
            out.write(file.getValue());
            out.closeEntry();
        }
        files = null;
    }
}
