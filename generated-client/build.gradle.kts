buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath("org.yaml:snakeyaml:2.0")
    }
}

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

repositories {
    mavenCentral()
}

dependencies {
    val retrofitVersion: String by project

    // Dependencies of the generated code. Check out `build.gradle` in your build folder later if you're curious.
    val moshiVersion = "1.15.2"
    implementation("com.squareup.moshi:moshi-kotlin:$moshiVersion")
    implementation("com.squareup.moshi:moshi-adapters:$moshiVersion")
    implementation("com.squareup.okhttp3:logging-interceptor:5.3.2")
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
    sourceUrl = "https://api.stadiamaps.com/openapi.yaml"
    target = file("openapi.yaml")
}

tasks.register("patchOpenAPISpec") {
    doLast {
        val openApiFile = file("openapi.yaml")
        val originalText = openApiFile.readText()

        // Keep each branch's required fields from leaking into the other branch
        // of the generated Route200Response. See RELEASE.md and
        // https://github.com/OpenAPITools/openapi-generator/issues/18167.
        val yaml = Yaml()
        val root = yaml.load<Map<String, Any>>(originalText)?.toMutableMap() ?: mutableMapOf()

        val components = (root["components"] as? Map<*, *>)!!.toMutableMap()
        val schemas = (components["schemas"] as? Map<*, *>)!!.toMutableMap()

        val routeResponse = (schemas["routeResponse"] as? Map<*, *>)!!.toMutableMap()
        routeResponse.remove("required")
        schemas["routeResponse"] = routeResponse

        val osrmBaseApiResponse = (schemas["osrmBaseApiResponse"] as? Map<*, *>)!!.toMutableMap()
        osrmBaseApiResponse.remove("required")
        schemas["osrmBaseApiResponse"] = osrmBaseApiResponse

        components["schemas"] = schemas
        root["components"] = components

        openApiFile.writeText(yaml.dump(root))

    }
}

tasks.named("patchOpenAPISpec").configure {
    dependsOn("downloadOpenAPISpec")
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
    inputSpec.set(file("openapi.yaml").path)
    apiPackage.set("com.stadiamaps.api")
    packageName.set("com.stadiamaps.api")
    modelPackage.set("com.stadiamaps.api.models")
    // Moshi needs a custom adapter for the scalar speedLimit oneOf. See RELEASE.md.
    schemaMappings.put("speedLimit", "com.stadiamaps.api.models.SpeedLimit")
    templateDir.set(file("templates").path)
    outputDir.set(generatedClientDir.toString())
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
            version = "7.2.0"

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
