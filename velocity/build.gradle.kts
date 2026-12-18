import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("buildlogic.java-platform-conventions")
    kotlin("jvm") version "2.3.0"
    kotlin("plugin.serialization") version "2.3.0"
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

repositories {
    maven("https://s01.oss.sonatype.org/content/repositories/snapshots/")
    maven("https://repo.papermc.io/repository/maven-public/")
    mavenCentral()
}

dependencies {
    implementation(kotlin("stdlib"))
    implementation(project(":api"))
    implementation(project(":webserver", "shadow"))

    compileOnly("com.velocitypowered:velocity-api:3.4.0-SNAPSHOT")
    annotationProcessor("com.velocitypowered:velocity-api:3.4.0-SNAPSHOT")
    compileOnly("com.electronwill.night-config:toml:3.8.0")
    testImplementation("com.electronwill.night-config:toml:3.8.0")

    implementation("org.bstats:bstats-velocity:3.0.2")

    implementation("org.incendo:cloud-velocity:2.0.0-beta.13") { exclude("org.checkerframework") }

    implementation("io.ktor:ktor-client-okhttp:3.4.0")

    implementation(platform("io.github.jan-tennert.supabase:bom:3.4.1"))
    implementation("io.github.jan-tennert.supabase:supabase-kt")
    implementation("io.github.jan-tennert.supabase:postgrest-kt")
    implementation("io.github.jan-tennert.supabase:auth-kt")
    implementation("io.github.jan-tennert.supabase:realtime-kt")
}

tasks.shadowJar {
    minimize {
        exclude(project(":webserver"))
        exclude(dependency("io.ktor:.*"))
        exclude(dependency("com.squareup.okhttp3:.*"))
        exclude(dependency("io.github.jan-tennert.supabase:.*"))
    }
    mergeServiceFiles()
    relocate("io.leangen.geantyref", "forcepack.libs.geantyref")
    relocate("org.bstats", "com.convallyria.forcepack.velocity.libs.bstats")
    relocate("org.glassfish.jaxb", "com.convallyria.forcepack.libs.jaxb")
    relocate("org.objectweb.asm", "com.convallyria.forcepack.libs.asm")

    // relocate supabase dependencies
//    relocate("io.github.jan-tennert.supabase", "com.convallyria.forcepack.libs.supabase")

}
