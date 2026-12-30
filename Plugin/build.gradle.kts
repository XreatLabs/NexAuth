import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.gradle.api.attributes.java.TargetJvmVersion
import java.io.DataInputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipFile

plugins {
    id("java")
    id("com.gradleup.shadow") version "9.6.1"
    id("net.kyori.blossom").version("2.2.0")
    id("java-library")
    id("xyz.kyngs.mcupload.plugin").version("0.3.4")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}

// Paper 26.x and Velocity 4.x are published for Java 25, but the jar must keep loading on the
// Java 21 servers that older Paper releases run on, so compile with a 25 JDK to Java 21 bytecode.
tasks.named<JavaCompile>("compileJava") {
    options.release.set(21)
}

configurations.matching { it.name.endsWith("Classpath") }.configureEach {
    attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 25)
}

mcupload {
    file = tasks.shadowJar
    swallowErrors = true
    platforms {
        modrinth {
            loaders = listOf("paper", "purpur", "velocity")
            projectId = "WaMwI8ct"
            gameVersions = listOf(
                "26.4.1", "26.4", "26.3", "26.2", "26.1.2", "26.1.1", "26.1",
                "1.21.11", "1.21.10", "1.21.9", "1.21.8", "1.21.7", "1.21.6", "1.21.5", "1.21.4", "1.21.3", "1.21.2", "1.21.1", "1.21",
                "1.20.6", "1.20.5", "1.20.4", "1.20.3", "1.20.2", "1.20.1", "1.20",
                "1.19.4", "1.19.3", "1.19.2", "1.19.1", "1.19",
                "1.18.2", "1.18.1", "1.18",
                "1.17.1", "1.17",
                "1.16.5", "1.16.4", "1.16.3", "1.16.2", "1.16.1", "1.16",
                "1.15.2", "1.15.1", "1.15",
                "1.14.4", "1.14.3", "1.14.2", "1.14.1", "1.14",
                "1.13.2", "1.13.1", "1.13",
            )
            token = System.getenv("MODRINTH_TOKEN")
        }
        polymart {
            apiKey = System.getenv("POLYMART_TOKEN")
            resourceId = "2179"
        }
        github {
            token = System.getenv("GITHUB_TOKEN")
            repository = "xreatlabs/NexAuth"
        }
        discord {
            webhookUrl = System.getenv("DISCORD_WEBHOOK_URL")
            configureEmbed {
                setColor(0x0398FC)
            }
        }
    }
    datasource {
        file {
            readmeFile = "README.md"
            changelogFile = "CHANGELOG.md"
        }
    }
}

repositories {
    // mavenLocal()
    maven { url = uri("https://repo.opencollab.dev/maven-snapshots/") }
    maven { url = uri("https://repo.opencollab.dev/maven-releases/") }
    maven { url = uri("https://repo.papermc.io/repository/maven-public/") }
    maven { url = uri("https://hub.spigotmc.org/nexus/") }
    maven { url = uri("https://repo.kyngs.xyz/public/") }
    maven { url = uri("https://mvn.exceptionflug.de/repository/exceptionflug-public/") }
    maven { url = uri("https://repo.dmulloy2.net/repository/public/") }
    maven { url = uri("https://repo.alessiodp.com/releases/") }
    maven { url = uri("https://jitpack.io/") }
    maven { url = uri("https://s01.oss.sonatype.org/content/repositories/snapshots/") }
    maven { url = uri("https://repo.codemc.io/repository/maven-releases/") }
    maven { url = uri("https://repo.codemc.io/repository/maven-snapshots/") }
}

sourceSets {
    main {
        blossom {
            javaSources {
                property("version", project.version.toString())
            }
        }
    }
}



// Shared by the shaded jar and libby.json, so downloaded libraries are relocated the same way.
val relocations = listOf(
    "co.aikar.acf" to "xyz.xreatlabs.nexauth.lib.acf",
    "com.github.benmanes.caffeine" to "xyz.xreatlabs.nexauth.lib.caffeine",
    "com.electronwill.nightconfig" to "xyz.xreatlabs.nexauth.lib.nightconfig",
    "com.typesafe.config" to "xyz.xreatlabs.nexauth.lib.hocon",
    "com.zaxxer.hikari" to "xyz.xreatlabs.nexauth.lib.hikari",
    "org.mariadb" to "xyz.xreatlabs.nexauth.lib.mariadb",
    "org.bstats" to "xyz.xreatlabs.nexauth.lib.metrics",
    "org.intellij" to "xyz.xreatlabs.nexauth.lib.intellij",
    "org.jetbrains" to "xyz.xreatlabs.nexauth.lib.jetbrains",
    "io.leangen.geantyref" to "xyz.xreatlabs.nexauth.lib.reflect",
    "net.kyori.option" to "xyz.xreatlabs.nexauth.lib.option",
    "org.spongepowered.configurate" to "xyz.xreatlabs.nexauth.lib.configurate",
    "net.byteflux.libby" to "xyz.xreatlabs.nexauth.lib.libby",
    "org.postgresql" to "xyz.xreatlabs.nexauth.lib.postgresql",
    "com.github.retrooper.packetevents" to "xyz.xreatlabs.nexauth.lib.packetevents.api",
    "io.github.retrooper.packetevents" to "xyz.xreatlabs.nexauth.lib.packetevents.platform",
)

// PacketEvents is built against Adventure 4.26. Servers older than 1.21.10 lack parts of that and
// 26.x has removed parts of it, so it gets a private copy and never touches the server's. NexAuth
// itself keeps using the server's Adventure, which is why this is shaded in a separate step.
val packetEventsBundle: Configuration by configurations.creating {
    attributes {
        attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 21)
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
    }
}

val packetEventsJar by tasks.registering(ShadowJar::class) {
    archiveFileName.set("packetevents-bundle.jar")
    destinationDirectory.set(layout.buildDirectory.dir("packetevents"))
    configurations = listOf(packetEventsBundle)
    relocate("net.kyori", "xyz.xreatlabs.nexauth.lib.packetevents.kyori")
    relocations.filter { it.first.endsWith(".packetevents") }.forEach { (from, to) -> relocate(from, to) }
    mergeServiceFiles()
    exclude("META-INF/MANIFEST.MF", "META-INF/maven/**", "META-INF/LICENSE*")
}

tasks.withType<ShadowJar> {
    archiveFileName.set("NexAuth.jar")

    dependencies {
        exclude(dependency("org.slf4j:.*:.*"))
        exclude(dependency("org.checkerframework:.*:.*"))
        exclude(dependency("com.google.errorprone:.*:.*"))
        exclude(dependency("com.google.protobuf:.*:.*"))
    }

    relocations.forEach { (from, to) -> relocate(from, to) }
}

tasks.shadowJar {
    from(packetEventsJar.map { zipTree(it.archiveFile) }) { exclude("META-INF/MANIFEST.MF") }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

// Ensure normal builds produce the shaded jar and avoid confusion with a thin jar
tasks.named<Jar>("jar") {
    enabled = false
}

tasks.named("assemble") {
    dependsOn(tasks.shadowJar)
}

tasks.named("build") {
    dependsOn(tasks.shadowJar)
}

tasks.withType<Jar> {
    from("../LICENSE.txt")
}

// Libraries the plugin downloads at runtime instead of shading. `libbyJson` writes them to
// libby.json, which Libby reads on startup (replaces the unpublished libby Gradle plugin).
val libby: Configuration by configurations.creating
configurations.compileOnly { extendsFrom(libby) }
// Downloaded at runtime but never compiled against, and resolved on its own so its versions don't
// have to agree with the compile classpath.
val libbyRuntime: Configuration by configurations.creating
listOf(libby, libbyRuntime).forEach {
    it.attributes {
        attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 21)
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
    }
}

// Provided by the server/proxy (or unused), so never downloaded.
val libbyExcluded = listOf("org\\.slf4j", "org\\.checkerframework", "com\\.google\\.errorprone", "com\\.google\\.protobuf")
    .map { Regex("$it:.*:.*") }

// Libby relocates downloads with ASM 9.7.1, which reads class files up to Java 24 (68). A newer
// class anywhere in a jar (including META-INF/versions) stops the server at startup.
fun requireRelocatable(jar: File) {
    ZipFile(jar).use { zip ->
        zip.entries().asSequence().filter { it.name.endsWith(".class") }.forEach { entry ->
            val header = DataInputStream(zip.getInputStream(entry)).use { it.readInt(); it.readInt() }
            val major = header and 0xFFFF
            check(major <= 68) {
                "${jar.name}: ${entry.name} has class version $major, which Libby cannot relocate"
            }
        }
    }
}

val libbyJson by tasks.registering {
    val output = layout.buildDirectory.file("libby/libby.json")
    outputs.file(output)
    outputs.upToDateWhen { false }
    doLast {
        fun dotted(value: String) = value.replace(".", "{}")
        val digest = MessageDigest.getInstance("SHA-256")
        // Downloaded Adventure comes from libbyRuntime alone, never from a compile dependency.
        val compiled = libby.resolvedConfiguration.resolvedArtifacts
            .filterNot { it.moduleVersion.id.group == "net.kyori" && it.name.startsWith("adventure") }
        val modules = compiled.map { it.moduleVersion.id.module }.toSet()
        val runtimeOnly = libbyRuntime.resolvedConfiguration.resolvedArtifacts
            .filter { it.moduleVersion.id.module !in modules }
        val libraries = (compiled + runtimeOnly)
            .filter { artifact -> libbyExcluded.none { it.matches(artifact.moduleVersion.id.toString()) } }
            .map { artifact ->
                val id = artifact.moduleVersion.id
                buildMap<String, String> {
                    put("group", dotted(id.group))
                    put("name", id.name)
                    put("version", id.version)
                    artifact.classifier?.let { put("classifier", it) }
                    if (artifact.type == "jar") {
                        requireRelocatable(artifact.file)
                        put("checksum", Base64.getEncoder().encodeToString(digest.digest(artifact.file.readBytes())))
                    }
                }
            }
        val urls = project.repositories.filterIsInstance<MavenArtifactRepository>()
            .map { it.url.toString() }
            .filter { it.startsWith("http") }
        output.get().asFile.writeText(
            groovy.json.JsonOutput.toJson(
                mapOf("version" to 0, "libraries" to libraries, "repositories" to urls, "relocations" to relocations.associate { (from, to) -> dotted(from) to dotted(to) })
            )
        )
    }
}

sourceSets.main { resources.srcDir(libbyJson.map { it.outputs.files.singleFile.parentFile }) }

// Unique snapshot of 2.15.2; move to the release once it is published.
val packetEventsVersion = "2.15.2-20261225.195852-16"

dependencies {
    //API
    implementation(project(":API"))

    //Velocity
    annotationProcessor("com.velocitypowered:velocity-api:4.4.1")
    compileOnly("com.velocitypowered:velocity-api:4.4.1")
    // Bundled by the proxy at runtime; the embedded limbo encodes its registries with it.
    compileOnly("net.kyori:adventure-nbt:5.2.0")

    //MySQL
    libby("org.mariadb.jdbc:mariadb-java-client:3.5.11")
    libby("com.zaxxer:HikariCP:7.1.0")

    //SQLite
    libby("org.xerial:sqlite-jdbc:3.55.0.0")

    //PostgreSQL
    libby("org.postgresql:postgresql:42.7.15")

    //ACF
    libby("com.github.kyngs.commands:acf-velocity:7d5bf7cac0")
    libby("com.github.kyngs.commands:acf-paper:7d5bf7cac0")

    //Utils
    libby("com.github.ben-manes.caffeine:caffeine:3.3.1")
    libby("com.electronwill.night-config:toml:3.9.0")
    libby("com.electronwill.night-config:core:3.9.0")
    libby("org.spongepowered:configurate-hocon:4.2.0")
    libby("org.spongepowered:configurate-yaml:4.2.0")
    libby("at.favre.lib:bcrypt:0.10.2")
    libby("dev.samstevens.totp:totp:1.7.1")
    compileOnly("dev.simplix:protocolize-api:2.4.3")
    // Newest release without Java 25 classes (see requireRelocatable).
    libby("org.bouncycastle:bcprov-jdk18on:1.82")
    libby("org.apache.commons:commons-email:1.6.0")
    libby("com.github.kyngs:LegacyMessage:0.2.0")

    //Geyser
    // Exclude transitive Geyser common: its mavenLocal jar bundles an old un-relocated gson
    // that shadows the real one on the compile classpath and breaks compilation.
    compileOnly("org.geysermc.floodgate:api:2.2.5-SNAPSHOT") {
        exclude(group = "org.geysermc.geyser")
    }
    //LuckPerms
    compileOnly("net.luckperms:api:5.5")

    //Velocity multi-proxy support
    compileOnly("com.github.ProxioDev.ValioBungee:RedisBungee-Velocity:0.13.0")

    // Adventure for servers that lack it. Servers' own classes take precedence, so keep these old:
    // a newer jar adds classes that an older server lacks, and they then call into that server's
    // Adventure and fail.
    listOf("adventure-api", "adventure-key", "adventure-text-minimessage").forEach {
        libbyRuntime("net.kyori:$it") { version { strictly("4.14.0") } }
    }

    //BStats
    libby("org.bstats:bstats-velocity:3.2.1")
    libby("org.bstats:bstats-bukkit:3.2.1")

    //Paper
    compileOnly("io.papermc.paper:paper-api:26.4.1.build.90-beta")
    //compileOnly "com.comphenix.protocol:ProtocolLib:5.1.0"
    // Shaded rather than downloaded: 26.4.1 support only exists in a snapshot build so far, and the
    // jar must ship the exact build it was tested with. See packetEventsJar.
    compileOnly("com.github.retrooper:packetevents-spigot:$packetEventsVersion")
    packetEventsBundle("com.github.retrooper:packetevents-spigot:$packetEventsVersion") {
        exclude(group = "com.google.code.gson")
    }
    compileOnly("io.netty:netty-all:4.2.22.Final")
    compileOnly("com.mojang:datafixerupper:5.0.28") //I hate this so much
    compileOnly("org.apache.logging.log4j:log4j-core:2.26.1")

    //Libby
    implementation("xyz.kyngs.libby:libby-bukkit:1.7.1")
    implementation("xyz.kyngs.libby:libby-velocity:1.7.1")
    implementation("xyz.kyngs.libby:libby-paper:1.7.1")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.google.code.gson:gson:2.15.0")
    testImplementation("com.github.kyngs.commands:acf-paper:7d5bf7cac0")
    testImplementation("com.github.ben-manes.caffeine:caffeine:3.3.1")
    testImplementation("com.google.guava:guava:33.8.0-jre")
    // Match the Adventure API selected by the current Paper/Velocity compile classpath.
    testImplementation(platform("net.kyori:adventure-bom:5.2.0"))
    testImplementation("net.kyori:adventure-api")
    testImplementation("net.kyori:adventure-nbt")
    testImplementation("net.kyori:adventure-text-serializer-plain")
    testImplementation("org.bouncycastle:bcprov-jdk18on:1.82")
    testImplementation("org.bstats:bstats-base:3.2.1")
    // Lets tests run the plugin's own configuration, messages and SQLite database.
    testImplementation("net.kyori:adventure-text-minimessage")
    testImplementation("com.electronwill.night-config:toml:3.9.0")
    testImplementation("com.electronwill.night-config:core:3.9.0")
    testImplementation("org.spongepowered:configurate-hocon:4.2.0")
    testImplementation("com.github.kyngs:LegacyMessage:0.2.0")
    testImplementation("com.zaxxer:HikariCP:7.1.0")
    testImplementation("at.favre.lib:bcrypt:0.10.2")
    testImplementation("dev.samstevens.totp:totp:1.7.1")
    testImplementation("org.apache.logging.log4j:log4j-core:2.26.1")
    testRuntimeOnly("org.xerial:sqlite-jdbc:3.55.0.0")
    testImplementation("org.mariadb.jdbc:mariadb-java-client:3.5.11")
    testRuntimeOnly("org.postgresql:postgresql:42.7.15")
    testImplementation("io.netty:netty-all:4.2.22.Final")

    testImplementation("com.github.retrooper:packetevents-api:$packetEventsVersion")

    // ArchUnit for architecture boundary tests
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<ProcessResources> {
    outputs.upToDateWhen { false }
    filesMatching("plugin.yml") {
        expand(mapOf("version" to version))
    }
    filesMatching("paper-plugin.yml") {
        expand(mapOf("version" to version))
    }
}
