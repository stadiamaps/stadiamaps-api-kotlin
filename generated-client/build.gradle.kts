buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath("org.yaml:snakeyaml:2.7")
        // Override the generator's build-only dependencies until it ships the security fixes.
        classpath("com.github.jknack:handlebars:4.6.1") // GHSA-r4gv-qr8j-p3pg
        classpath("com.google.guava:guava:33.8.0-jre") // GHSA-xxph-c9ww-hj94
    }
}

import groovy.json.JsonOutput
import org.gradle.api.DefaultTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

import org.yaml.snakeyaml.Yaml

plugins {
    kotlin("jvm")
    id("org.openapi.generator") version "7.28.0"
    `maven-publish`
    signing
    id("org.jetbrains.dokka") version "1.9.20"
    id("tech.yanand.maven-central-publish") version "1.3.0"
}

val stagingDir = layout.buildDirectory.dir("staging-deploy").get()
val generatedClientDir = layout.buildDirectory.dir("generated").get()
val openApiSnapshot = layout.projectDirectory.file("openapi.yaml")
val patchedOpenApiSpec = layout.buildDirectory.file("openapi/openapi.json")

repositories {
    mavenCentral()
}

dependencies {
    val retrofitVersion: String by project

    // Dependencies of the generated code. Check out `build.gradle` in your build folder later if you're curious.
    val moshiVersion = "1.15.2"
    implementation("com.squareup.moshi:moshi-kotlin:$moshiVersion")
    implementation("com.squareup.moshi:moshi-adapters:$moshiVersion")
    implementation("com.squareup.okhttp3:logging-interceptor:5.5.1")
    implementation("com.squareup.retrofit2:retrofit:$retrofitVersion")
    implementation("com.squareup.retrofit2:converter-moshi:$retrofitVersion")
    implementation("com.squareup.retrofit2:converter-scalars:$retrofitVersion")

    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(17)
}

java {
    withSourcesJar()
}

tasks.test {
    useJUnitPlatform()
}

// Fetch a spec snapshot for manual review before regenerating the client.
open class DownloadResource : DefaultTask() {
    @get:Input
    lateinit var sourceUrl: String

    @get:OutputFile
    lateinit var target: File

    @TaskAction
    fun download() {
        ant.withGroovyBuilder {
            "get"("src" to sourceUrl, "dest" to target)
        }
    }
}

tasks.register("downloadOpenAPISpec", DownloadResource::class.java) {
    sourceUrl = providers.gradleProperty("openApiSpecUrl").getOrElse("https://api.stadiamaps.com/openapi.yaml")
    target = openApiSnapshot.asFile
}

tasks.register("patchOpenAPISpec") {
    inputs.file(openApiSnapshot)
    outputs.file(patchedOpenApiSpec)

    doLast {
        // The current Moshi generator merges oneOf branches, including branch-specific requirements.
        // Relax the top-level fields of each branch only in the generator input. See RELEASE.md.
        val yaml = Yaml()
        @Suppress("UNCHECKED_CAST")
        fun schemaObject(value: Any?) = value as MutableMap<String, Any>

        val spec = yaml.load<MutableMap<String, Any>>(openApiSnapshot.asFile.readText())
        val components = schemaObject(spec.getValue("components"))
        val schemas = schemaObject(components.getValue("schemas"))

        schemaObject(schemas.getValue("routeResponse")).remove("required")
        schemaObject(schemas.getValue("osrmBaseApiResponse")).remove("required")

        val osrmMapMatchResponse = schemaObject(schemas.getValue("osrmMapMatchResponse"))
        val osrmMapMatchParts = osrmMapMatchResponse.getValue("allOf") as List<*>
        for (part in osrmMapMatchParts) {
            schemaObject(part).remove("required")
        }

        val output = patchedOpenApiSpec.get().asFile
        output.parentFile.mkdirs()
        output.writeText(JsonOutput.toJson(spec))
    }
}

tasks.named<Jar>("sourcesJar").configure {
    dependsOn("openApiGenerate")
}

tasks.dokkaHtml {
    dependsOn("openApiGenerate")
    outputDirectory.set(layout.buildDirectory.dir("dokkaHtml"))
    dokkaSourceSets {
        configureEach {
            reportUndocumented.set(true)
            jdkVersion.set(11)
        }
    }
}

tasks.register<Jar>("dokkaJavadocJar") {
    dependsOn("dokkaHtml")
    archiveClassifier.set("javadoc")
    from(tasks.dokkaHtml)
}

openApiGenerate {
    generatorName.set("kotlin")
    library.set("jvm-retrofit2")
    groupId.set("com.stadiamaps")
    inputSpec.set(patchedOpenApiSpec)
    apiPackage.set("com.stadiamaps.api")
    packageName.set("com.stadiamaps.api")
    modelPackage.set("com.stadiamaps.api.models")
    // Moshi needs a custom adapter for the scalar speedLimit oneOf. See RELEASE.md.
    schemaMappings.put("speedLimit", "com.stadiamaps.api.models.SpeedLimit")
    schemaMappings.put("linearCostFactors_inner", "com.stadiamaps.api.models.LinearCostFactor")
    schemaMappings.put("locateEdgeInfo_levels_inner", "com.stadiamaps.api.models.LocateEdgeLevel")
    templateDir.set(file("templates").path)
    outputDir.set(generatedClientDir.toString())
}

tasks.openApiGenerate.configure {
    dependsOn("patchOpenAPISpec")
}

// Generate from the checked-in snapshot so builds use the reviewed schema and patches.
tasks.compileKotlin.configure {
    dependsOn(tasks.openApiGenerate)
}

sourceSets {
    val main by getting
    main.kotlin.srcDir("${generatedClientDir}/src/main/kotlin")
}

publishing {
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/stadiamaps/stadiamaps-api-kotlin")
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }

        maven {
            name = "local"
            url = stagingDir.asFile.toURI()
        }
    }

    publications {
        create<MavenPublication>("publication") {
            groupId = "com.stadiamaps"
            artifactId = "api"
            version = "8.0.0"

            from(components["java"])

            // Add the Dokka Javadoc jar as an artifact
            artifact(tasks["dokkaJavadocJar"]) {
                classifier = "javadoc"
            }


            pom {
                name = "Stadia Maps Kotlin API"
                description = "An API client library for accessing the Stadia Maps Geospatial APIs"
                url = "https://github.com/stadiamaps/stadiamaps-api-kotlin"
                inceptionYear = "2023"
                licenses {
                    license {
                        name = "BSD-3-Clause"
                        url = "https://spdx.org/licenses/BSD-3-Clause.html"
                    }
                }
                developers {
                    developer {
                        name = "Ian Wagner"
                        organization = "Stadia Maps"
                        organizationUrl = "https://stadiamaps.com/"
                    }
                }
                scm {
                    connection = "scm:git:https://github.com/stadiamaps/stadiamaps-api-kotlin.git"
                    developerConnection = "scm:git:ssh://github.com/stadiamaps/stadiamaps-api-kotlin.git"
                    url = "http://github.com/stadiamaps/stadiamaps-api-kotlin"
                }
            }

        }
    }
}

signing {
    val signingKey = System.getenv("GPG_PRIVATE_KEY")
    val signingKeyPassphrase = System.getenv("MAVEN_GPG_PASSPHRASE")
    useInMemoryPgpKeys(signingKey, signingKeyPassphrase)

    sign(publishing.publications["publication"])
}

mavenCentral {
    repoDir = stagingDir
    authToken = System.getenv("MAVEN_CENTRAL_TOKEN")
    publishingType = "AUTOMATIC"
}
