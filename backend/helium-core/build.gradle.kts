plugins {
    java
    id("org.springframework.boot") version "3.5.15" apply false
    id("io.spring.dependency-management") version "1.1.7" apply false
}

import java.io.File

group = "com.helium"
version = "0.1.0-SNAPSHOT"

allprojects {
    group = rootProject.group
    version = rootProject.version
}

subprojects {
    apply(plugin = "java")
    apply(plugin = "io.spring.dependency-management")

    configure<io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension> {
        imports {
            mavenBom("org.springframework.boot:spring-boot-dependencies:3.5.15")
        }
    }

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    // Keep method parameter names in bytecode. Spring Data binds ":name" query
    // parameters (and Spring MVC binds @PathVariable/@RequestParam) by these names.
    // The Spring Boot plugin adds this only to :app, so modules need it here.
    tasks.withType<JavaCompile>().configureEach {
        options.compilerArgs.add("-parameters")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        val path = System.getenv("PATH")
        if (path != null) {
            environment(
                "PATH",
                path.split(File.pathSeparator)
                    .filterNot { it.startsWith("\"") && it.endsWith("\"") }
                    .joinToString(File.pathSeparator)
            )
        }
    }

    dependencies {
        add("testImplementation", "org.junit.jupiter:junit-jupiter")
        add("testRuntimeOnly", "org.junit.platform:junit-platform-launcher")
    }
}
