plugins {
    kotlin("jvm") version "2.4.21"
    application
}
kotlin { jvmToolchain(21) }
sourceSets["main"].kotlin.srcDirs("src", "../../app/src/main/java/com/example/samassist/agent")
dependencies {
    implementation("com.google.ai.edge.litertlm:litertlm-jvm:0.20.0")
    implementation("org.json:json:20250517")
}
application { mainClass.set("HarnessKt") }
tasks.named<JavaExec>("run") {
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    jvmArgs("-Xmx6g", "--enable-native-access=ALL-UNNAMED")
}
