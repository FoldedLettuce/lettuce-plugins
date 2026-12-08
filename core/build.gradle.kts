plugins { java }

group = "xyz.foldedlettuce"
version = "1.20.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://jitpack.io") // VaultAPI
}

dependencies {
    // Match this to your Paper version (the server log prints "Implementing API version ...")
    compileOnly("io.papermc.paper:paper-api:${findProperty("paperApi") ?: "26.3.build.211-stable"}")
    compileOnly("net.luckperms:api:5.4")
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1") { isTransitive = false }
}

sourceSets.main { java.srcDir("../common/src") } // version check shared with the other plugins

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.jar { archiveFileName.set("LettuceCore-${project.version}.jar") }
