import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    java
    id("com.gradleup.shadow") version "8.3.5"
}

group = "com.openrealm"
version = "1.0.0"
description = "Cross-version modular PVP utility items plugin for Spigot/Paper (1.8.8 - 26.3)"

val spigotVersion = "1.8.8-R0.1-SNAPSHOT"
val packetEventsVersion = "2.14.0"
val nbtApiVersion = "2.16.1"
val xSeriesVersion = "13.7.1"
val junitVersion = "5.10.2"
val mockitoVersion = "4.11.0"

repositories {
    mavenCentral()
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/") {
        name = "spigotmc-repo"
    }
    maven("https://repo.codemc.io/repository/maven-releases/") {
        name = "codemc-releases"
    }
    maven("https://repo.codemc.io/repository/maven-public/") {
        name = "codemc-public"
    }
}

dependencies {
    // Spigot API 1.8.8 compile baseline ensures zero accidental calls to newer-only methods
    compileOnly("org.spigotmc:spigot-api:$spigotVersion")

    // Hard runtime dependency: PacketEvents 2.x (supports 1.8.8 ~ 26.3)
    compileOnly("com.github.retrooper:packetevents-spigot:$packetEventsVersion")

    // Shaded cross-version Item NBT API (1.8.8 ~ 26.3, handles 1.20.5+ custom_data automatically)
    implementation("de.tr7zw:item-nbt-api:$nbtApiVersion")

    // Shaded cross-version Material / Sound / Potion compatibility (Java 8 bytecode)
    implementation("com.github.cryptomorin:XSeries:$xSeriesVersion")

    // Unit testing (include compileOnly APIs on test classpath)
    testImplementation("org.spigotmc:spigot-api:$spigotVersion")
    testImplementation("com.github.retrooper:packetevents-spigot:$packetEventsVersion")
    testImplementation("org.junit.jupiter:junit-jupiter:$junitVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.mockito:mockito-core:$mockitoVersion")
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    // Use release flag only on Java 8-20 for compatibility with Java 25+
    // options.release.set(8)
    // Instead, explicitly set source and target for broader JDK compatibility
}

tasks.processResources {
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.test {
    useJUnitPlatform()
}

tasks.named<ShadowJar>("shadowJar") {
    archiveClassifier.set("")
    archiveBaseName.set(project.name)
    archiveVersion.set(project.version.toString())

    relocate("de.tr7zw.changeme.nbtapi", "com.openrealm.pvputility.libs.nbtapi")
    relocate("com.cryptomorin.xseries", "com.openrealm.pvputility.libs.xseries")

    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}

tasks.jar {
    archiveClassifier.set("thin")
}

tasks.build {
    dependsOn(tasks.named("shadowJar"))
}
