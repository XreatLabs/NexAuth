plugins {
    id("java-library")
    id("maven-publish")
    id("java")
}

repositories {
    mavenCentral()
}

dependencies {
    // These types appear in public signatures. Consumers need them on their compile
    // classpath, while the server provides them at runtime.
    compileOnlyApi("com.google.guava:guava:33.8.0-jre")
    compileOnlyApi("net.kyori:adventure-api:4.14.0")
    compileOnlyApi("org.jetbrains:annotations:26.1.0")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-parameters")
}

tasks.named<JavaCompile>("compileJava") {
    options.release.set(21)
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
    withSourcesJar()
    withJavadocJar()
}

tasks.withType<Jar>().configureEach {
    from(rootProject.file("LICENSE"))
    manifest.attributes("Implementation-Title" to "NexAuth API", "Implementation-Version" to project.version)
}

publishing {
    repositories {
        maven {
            name = "xreatlabsRepo"
            url = uri(
                "https://repo.xreatlabs.xyz/" + (if (project.version.toString()
                        .contains("SNAPSHOT")
                ) "snapshots" else "releases") + "/"
            )
            credentials(PasswordCredentials::class)
            authentication {
                create<BasicAuthentication>("basic")
            }
        }
    }
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            pom {
                name.set("NexAuth API")
                description.set("Plugin integration API for NexAuth on Paper and Velocity")
                url.set("https://github.com/XreatLabs/NexAuth")
                licenses {
                    license {
                        name.set("Mozilla Public License 2.0")
                        url.set("https://mozilla.org/MPL/2.0/")
                    }
                }
                scm {
                    url.set("https://github.com/XreatLabs/NexAuth")
                    connection.set("scm:git:https://github.com/XreatLabs/NexAuth.git")
                }
            }
        }
    }
}
