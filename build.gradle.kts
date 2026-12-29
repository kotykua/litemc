plugins {
    id("java")
    jacoco
    id("com.vanniktech.maven.publish") version "0.37.0"
    id("org.sonarqube") version "7.6.0.18749"
}

group = "io.github.kotykua"
version = findProperty("releaseVersion")?.toString() ?: "1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("com.google.code.gson:gson:2.15.0")
    compileOnly("org.jetbrains:annotations:26.1.0")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

sourceSets {
    test {
        java.srcDir("src/test/fixtures/installer")
    }
}

tasks.test {
    useJUnitPlatform()
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required = true
        html.required = true
    }
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        addBooleanOption("html5", true)
        addStringOption("Xdoclint:none", "-quiet")
    }
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()

    coordinates("io.github.kotykua", "litemc", version.toString())

    pom {
        name.set("LiteMC")
        description.set("A Java library for Minecraft: Java Edition launchers. Install vanilla and modded clients into isolated game directories.")
        inceptionYear.set("2026")
        url.set("https://github.com/kotykua/litemc")

        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("http://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
            }
        }

        developers {
            developer {
                id.set("kotykua")
                name.set("kotykua")
                url.set("https://github.com/kotykua")
            }
        }

        scm {
            url.set("https://github.com/kotykua/litemc")
            connection.set("scm:git:git://github.com/kotykua/litemc.git")
            developerConnection.set("scm:git:ssh://git@github.com/kotykua/litemc.git")
        }
    }
}

sonar {
    properties {
        property("sonar.projectKey", "kotykua_litemc")
        property("sonar.organization", "kotykua")
        property(
            "sonar.coverage.jacoco.xmlReportPaths",
            "${layout.buildDirectory.get().asFile}/reports/jacoco/test/jacocoTestReport.xml"
        )
    }
}