import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.gradle.jvm.tasks.Jar
import org.gradle.kotlin.dsl.support.serviceOf
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("net.fabricmc.fabric-loom")
    kotlin("jvm")
}

val mod_name: String = project.property("mod_name") as String

val libsDir = layout.buildDirectory.dir("libs")
val rootLibsDir = rootProject.layout.buildDirectory.dir("libs")
val softwareComponentFactory = project.serviceOf<SoftwareComponentFactory>()

val sourceSets = the<SourceSetContainer>()
val mainSourceSet = sourceSets.named("main").get()

val mainJavaDir = layout.buildDirectory.dir("preprocessed/main/java")
val mainKotlinDir = layout.buildDirectory.dir("preprocessed/main/kotlin")
val cheatJavaDir = layout.buildDirectory.dir("preprocessed/cheat/java")
val cheatKotlinDir = layout.buildDirectory.dir("preprocessed/cheat/kotlin")
val legitJavaDir = layout.buildDirectory.dir("preprocessed/legit/java")
val legitKotlinDir = layout.buildDirectory.dir("preprocessed/legit/kotlin")

fun SourceSet.configurePreprocessedVariant(javaDir: Provider<Directory>, kotlinDir: Provider<Directory>) {
    java.setSrcDirs(listOf(javaDir.get().asFile))
    (extensions.getByName("kotlin") as SourceDirectorySet).apply { setSrcDirs(listOf(kotlinDir.get().asFile)) }
    resources.setSrcDirs(mainSourceSet.resources.srcDirs)
    if (System.getProperty("idea.sync.active").toBoolean()) return
    compileClasspath += mainSourceSet.compileClasspath
    runtimeClasspath += mainSourceSet.runtimeClasspath - mainSourceSet.output
}

fun Configuration.copyAttributesFrom(other: Configuration) {
    other.attributes.keySet().forEach { key ->
        @Suppress("UNCHECKED_CAST")
        key as Attribute<Any>
        other.attributes.getAttribute(key)?.let { attributes.attribute(key, it) }
    }
}

val cheatSourceSet = sourceSets.create("cheat").apply { configurePreprocessedVariant(cheatJavaDir, cheatKotlinDir) }
val legitSourceSet = sourceSets.create("legit").apply { configurePreprocessedVariant(legitJavaDir, legitKotlinDir) }

if (! System.getProperty("idea.sync.active").toBoolean()) {
    sourceSets.named("test") {
        compileClasspath = cheatSourceSet.output + configurations["testCompileClasspath"]
        runtimeClasspath = output + cheatSourceSet.output + configurations["testRuntimeClasspath"]
    }

    tasks.named<KotlinCompile>("compileTestKotlin") { friendPaths.setFrom(cheatSourceSet.output) }
}

tasks.named<KotlinCompile>("compileCheatKotlin") {
    dependsOn("preprocessCheat")
    inputs.dir(File(sourceRoot(), "kotlin"))
    inputs.dir(cheatKotlinDir)

    compilerOptions { freeCompilerArgs.add("-Xjava-source-roots=${cheatJavaDir.get().asFile.invariantSeparatorsPath}") }
}

tasks.named<KotlinCompile>("compileKotlin") {
    dependsOn("preprocessMain")
    setSource(mainKotlinDir)
    compilerOptions { freeCompilerArgs.add("-Xjava-source-roots=${mainJavaDir.get().asFile.invariantSeparatorsPath}") }
}

tasks.named<JavaCompile>("compileCheatJava") {
    dependsOn("preprocessCheat", "compileCheatKotlin")
    inputs.dir(File(sourceRoot(), "java"))
    inputs.dir(cheatJavaDir)
    options.release.set(25)
    classpath += files(tasks.named<KotlinCompile>("compileCheatKotlin").flatMap { it.destinationDirectory })
}

tasks.named<JavaCompile>("compileJava") {
    dependsOn("preprocessMain", "compileKotlin")
    setSource(mainJavaDir)
    options.release.set(25)
    classpath += files(tasks.named<KotlinCompile>("compileKotlin").flatMap { it.destinationDirectory })
}

tasks.named("cheatClasses") {
    dependsOn("compileCheatKotlin", "compileCheatJava")
}

tasks.named<KotlinCompile>("compileLegitKotlin") {
    dependsOn("preprocessLegit")
    inputs.dir(File(sourceRoot(), "kotlin"))
    inputs.dir(legitKotlinDir)

    compilerOptions { freeCompilerArgs.add("-Xjava-source-roots=${legitJavaDir.get().asFile.invariantSeparatorsPath}") }
}

tasks.named<JavaCompile>("compileLegitJava") {
    dependsOn("preprocessLegit", "compileLegitKotlin")
    inputs.dir(File(sourceRoot(), "java"))
    inputs.dir(legitJavaDir)
    options.release.set(25)
    classpath += files(tasks.named<KotlinCompile>("compileLegitKotlin").flatMap { it.destinationDirectory })
}

tasks.named("legitClasses") {
    dependsOn("compileLegitKotlin", "compileLegitJava")
}

val jarCheat = tasks.register<ShadowJar>("jarCheat") {
    dependsOn("cheatClasses", "processCheatResources")
    from(cheatSourceSet.output)
    archiveClassifier.set("cheat")
    destinationDirectory.set(rootLibsDir)
    from(rootProject.file("LICENSE")) { rename("LICENSE", "LICENSE_$mod_name") }
}

val jarLegit = tasks.register<ShadowJar>("jarLegit") {
    dependsOn("legitClasses", "processLegitResources")
    from(legitSourceSet.output)
    archiveClassifier.set("legit")
    destinationDirectory.set(rootLibsDir)
    from(rootProject.file("LICENSE")) { rename("LICENSE", "LICENSE_$mod_name") }
}

val legitSourcesJar = tasks.register<Jar>("legitSourcesJar") {
    dependsOn("preprocessLegit")
    from(legitJavaDir)
    from(legitKotlinDir)
    archiveClassifier.set("sources")
    destinationDirectory.set(libsDir)
}

val cheatSourcesJar = tasks.register<Jar>("cheatSourcesJar") {
    dependsOn("preprocessCheat")
    from(cheatJavaDir)
    from(cheatKotlinDir)
    archiveClassifier.set("cheat-sources")
    destinationDirectory.set(libsDir)
}

val baseApiElements = configurations.named("apiElements")
val baseRuntimeElements = configurations.named("runtimeElements")

val cheatApiElements = configurations.create("cheatApiElements").apply {
    isCanBeConsumed = true
    isCanBeResolved = false
    extendsFrom(baseApiElements.get())
    copyAttributesFrom(baseApiElements.get())
    outgoing.artifact(jarCheat)
}

val cheatRuntimeElements = configurations.create("cheatRuntimeElements").apply {
    isCanBeConsumed = true
    isCanBeResolved = false
    extendsFrom(baseRuntimeElements.get())
    copyAttributesFrom(baseRuntimeElements.get())
    outgoing.artifact(jarCheat)
}

val cheatComponent = softwareComponentFactory.adhoc("cheat").apply {
    components.add(this)
    addVariantsFromConfiguration(cheatApiElements) { mapToMavenScope("compile") }
    addVariantsFromConfiguration(cheatRuntimeElements) { mapToMavenScope("runtime") }
}

tasks.named("assemble") {
    setDependsOn(listOf(jarCheat, jarLegit))
}