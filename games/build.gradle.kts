plugins {
    java
}

group = "xyz.foldedlettuce"
version = "2.76.0" // keep in sync with src/main/resources/plugin.yml

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // Paper 26.x uses the new version scheme (<mcver>.build.<n>), this grabs the newest 26.3 API build
    compileOnly("io.papermc.paper:paper-api:${findProperty("paperApi") ?: "26.3.build.+"}")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(25) // Paper 26.x needs Java 25
}

tasks.jar {
    // jar comes out as build/libs/LettuceGames-<version>.jar
    archiveFileName.set("LettuceGames-${project.version}.jar")
}

// Map messages are shared by /lg sg, /lg cr, /lg oitc and /lg hs, so a typed-out command ends up wrong in all but one.
val checkMapCommands by tasks.registering {
    val sources = files("src/main/java/xyz/foldedlettuce/lettucegames/SurvivalGames.java")
    inputs.files(sources)
    doLast {
        val typed = Regex("\"[^\"]*/lg (sg|cr|oitc|hs)")
        val bad = sources.files.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (typed.containsMatchIn(line)) "${f.name}:${i + 1}" else null }
        }
        if (bad.isNotEmpty()) throw GradleException("Use cmd(type) instead of typing a map command: $bad")
    }
}
tasks.compileJava { dependsOn(checkMapCommands) }

// the football resource pack travels in the jar so its hash matches the download
tasks.processResources {
    from("../resourcepack/dist") { into("pack") }
}
