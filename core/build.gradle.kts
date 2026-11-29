// Pure Kotlin/JVM: the time-left estimator and text formatting, tested on the desktop.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.google.truth:truth:1.4.4")
}

// Replay the estimator over real readings: ./gradlew :core:replay -Pcsv=data/a.csv[,b.csv] [-Ptune=phone|watch]
tasks.register<JavaExec>("replay") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.batteryleft.core.ReplayKt")
    workingDir = rootDir
    args = ((project.findProperty("csv") as String?)?.split(",") ?: emptyList()) +
        listOfNotNull((project.findProperty("tune") as String?)?.let { "--tune=$it" })
}
