buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("com.android.tools.build:gradle:8.2.2")
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:1.9.22")
    }
}

val customBuildRoot = providers.gradleProperty("omniBuildDir").orNull
if (!customBuildRoot.isNullOrBlank()) {
    allprojects {
        layout.buildDirectory.set(file("$customBuildRoot/${project.name}"))
    }
}
