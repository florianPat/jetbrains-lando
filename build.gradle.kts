import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.3.0"
    id("org.jetbrains.intellij.platform") version "2.20.0"
}

fun properties(key: String) = providers.gradleProperty(key)

group = properties("pluginGroup").get()
version = properties("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    testImplementation("org.junit.jupiter:junit-jupiter:5.13.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.13.4")
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:5.13.4")

    intellijPlatform {
        val localPath = properties("platformLocalPath").orNull
        if (localPath != null) {
            local(localPath)
        } else {
            phpstorm(properties("platformVersion"))
        }
        bundledPlugins(
            "com.jetbrains.php",
            "org.jetbrains.plugins.phpstorm-remote-interpreter",
            "org.jetbrains.plugins.phpstorm-docker",
            "Docker",
            "com.intellij.database",
            "com.intellij.php.tools.quality.phpstan",
        )
        testFramework(TestFrameworkType.Platform)
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

intellijPlatform {
    pluginConfiguration {
        name = properties("pluginName")
        ideaVersion {
            sinceBuild = properties("pluginSinceBuild")
            untilBuild = properties("pluginUntilBuild")
        }
    }
    buildSearchableOptions = false
}

tasks.test {
    useJUnitPlatform()
    inputs.property("landoItRoot", providers.environmentVariable("LANDO_IT_ROOT").orElse(""))
    inputs.property("landoItService", providers.environmentVariable("LANDO_IT_SERVICE").orElse(""))
}
