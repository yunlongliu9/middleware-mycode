import java.util.Properties

plugins {
    java
    id("com.diffplug.spotless") version "7.0.2"
}

// Load variables from .env
val dotenv = Properties().apply {
    val file = rootProject.file(".env")
    if (file.isFile) {
        file.inputStream().use { load(it) }
    }
}

// System environment takes priority over .env.
// Missing variables are omitted entirely.
val envCredentials: Map<String, String> =
    listOf("MW_USERNAME", "MW_PASSWORD").mapNotNull { name ->
        val value = providers.environmentVariable(name).orNull
            ?: dotenv.getProperty(name)

        value?.let { name to it }
    }.toMap()

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform("software.amazon.awssdk:bom:2.28.21"))
    implementation("software.amazon.awssdk:ec2")
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:cloudwatch")
    implementation("software.amazon.awssdk:sts")
    implementation("software.amazon.awssdk:iam")

    // openstack4j publishes no BOM, so keep core and connector in lockstep here
    val openstack4jVersion = "3.12"
    implementation("com.github.openstack4j.core:openstack4j-core:$openstack4jVersion")
    implementation("com.github.openstack4j.core.connectors:openstack4j-jersey2:$openstack4jVersion")

    implementation(platform("org.apache.logging.log4j:log4j-bom:2.26.1"))
    implementation("org.apache.logging.log4j:log4j-core")
    implementation("org.apache.logging.log4j:log4j-api")

    implementation(platform("org.glassfish.jersey:jersey-bom:2.45"))
    implementation("org.glassfish.jersey.bundles:jaxrs-ri")
    implementation("org.glassfish.jersey.containers:jersey-container-grizzly2-http")

    implementation(fileTree("lib") { include("**/*.jar") })
}

sourceSets {
    main {
        java {
            setSrcDirs(listOf("src/aufgabe1", "src/aufgabe2", "src/aufgabe3", "src/aufgabe4", "src/aufgabe5", "src/aufgabe6"))
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

tasks.named<Test>("test") {
    useJUnitPlatform()
    environment(envCredentials)
}

spotless {
    java {
        target("src/**/*.java")
        googleJavaFormat()
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

val mainClasses = mapOf(
    // Aufgabe 1
    "runA1RegistryClient" to "mw.client.MWRegistryClient",
    "runA1WebServiceClient" to "mw.client.MWWebServiceClient",
    "runA1PathServer" to "mw.path.MWPathServer",
    // Aufgabe 2
    "runA2CloudController" to "mw.hybridcloud.MWCloudController",
    "runA2TweetProvider" to "mw.hybridcloud.MWTweetProvider",
    // Aufgabe 3
    "runA3NameNode" to "mw.namenode.MWNameNode",
    "runA3DFSClient" to "mw.dfsclient.MWDFSClient",
    // Aufgabe 4
    "runA4MapReduce" to "mw.mapreduce.MWMapReduce",
    // Aufgabe 6
    "runA6ZooKeeperServer" to "mw.zookeeper.MWZooKeeperServer",
    "runA6ZooKeeperImplTest" to "mw.zookeeper.MWZooKeeperImplTest",
    "runA6ZooKeeperTest" to "mw.zookeeper.MWZooKeeperTest",
)

mainClasses.forEach { (taskName, cls) ->
    tasks.register<JavaExec>(taskName) {
        group = "assignments"
        description = "Runs $cls"
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass = cls
        standardInput = System.`in`

        environment(envCredentials)
    }
}

// Prints the runtime classpath, for running a main class with plain `java -cp`
tasks.register("printRuntimeClasspath") {
    group = "help"
    description = "Compiles the sources and prints the runtime classpath"
    dependsOn("classes")
    val runtimeClasspath = sourceSets.main.get().runtimeClasspath
    doLast { println(runtimeClasspath.asPath) }
}
