plugins {
    java
}

group = "dev.tearsmilk"
version = "aurum-199"

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
    mavenCentral()
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.273-stable")
    compileOnly(files("../prisonyfy/build/libs/Prisonyfy-1.0.0.jar"))
    testImplementation("io.papermc.paper:paper-api:26.3.build.273-stable")
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial", "-parameters"))
}

tasks.processResources {
    filteringCharset = "UTF-8"
}

val packZip by tasks.registering(Zip::class) {
    from("pack") {
        exclude("assets/coreshaders/**")
        exclude("assets/minecraft/shaders/core/item.vsh")
        exclude("assets/minecraft/shaders/core/item.fsh")
    }
    archiveFileName.set("Shadersfy.zip")
    destinationDirectory.set(layout.projectDirectory.dir("dist"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

val packZipCore by tasks.registering(Zip::class) {
    from("pack")
    archiveFileName.set("Shadersfy-coreshaders.zip")
    destinationDirectory.set(layout.projectDirectory.dir("dist"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.jar {
    archiveFileName.set("Shadersfy.jar")
}

tasks.test {
    useJUnitPlatform()
}

tasks.build {
    dependsOn(packZip, packZipCore)
}
