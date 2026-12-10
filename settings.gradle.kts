pluginManagement {
    val mavenProperties =
        java.util.Properties().apply {
            val source = settingsDir.resolve("maven.properties")
            require(source.isFile) { "Missing Maven mode configuration: $source" }
            source.inputStream().use { load(it) }
        }
    val localMaven = mavenProperties.getProperty("maven.local")?.trim()?.toBooleanStrictOrNull()
    require(localMaven != null) { "maven.properties must set maven.local=true or false" }
    val localMavenValidation =
        providers
            .gradleProperty("project.repositories.mavenLocal")
            .map { it.trim().toBooleanStrict() }
            .getOrElse(false)
    val localRepository =
        if (localMavenValidation) {
            val localMavenPath = providers.systemProperty("maven.repo.local").orNull
            require(localMavenPath != null && File(localMavenPath).isAbsolute) {
                "Local Maven validation requires -Dmaven.repo.local=/absolute/path/to/isolated-repository"
            }
            File(localMavenPath)
        } else {
            val configured =
                mavenProperties
                    .getProperty("maven.localRepository")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { File(it) }
                    ?: File(System.getProperty("user.home"), ".m2/repository")
            require(configured.isAbsolute) { "maven.localRepository must be an absolute path" }
            configured
        }

    System.setProperty("maven.repo.local", localRepository.absolutePath)
    settings.extra["mavenLocalEnabled"] = localMaven
    settings.extra["mavenLocalValidation"] = localMavenValidation

    repositories {
        if (localMaven) mavenLocal()
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

val localMavenEnabled = extra["mavenLocalEnabled"] as Boolean
val localMavenValidation = extra["mavenLocalValidation"] as Boolean

dependencyResolutionManagement {
    if (localMavenValidation) {
        val localMavenPath = providers.systemProperty("maven.repo.local").orNull
        require(localMavenPath != null && File(localMavenPath).isAbsolute) {
            "Local Maven validation requires -Dmaven.repo.local=/absolute/path/to/isolated-repository"
        }
        repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    } else {
        repositoriesMode.set(RepositoriesMode.PREFER_PROJECT)
    }
    repositories {
        if (localMavenValidation) {
            exclusiveContent {
                forRepository {
                    mavenLocal { name = "kotlinManiaLocalValidation" }
                }
                filter { includeGroup("io.github.kotlinmania") }
            }
        } else if (localMavenEnabled) {
            mavenLocal()
        }
        google()
        mavenCentral()
        if (localMavenValidation) {
            ivy("https://nodejs.org/dist") {
                name = "Node Distributions"
                patternLayout { artifact("v[revision]/[artifact](-v[revision]-[classifier]).[ext]") }
                metadataSources { artifact() }
                content { includeModule("org.nodejs", "node") }
            }
            ivy("https://github.com/yarnpkg/yarn/releases/download") {
                name = "Yarn Distributions"
                patternLayout { artifact("v[revision]/[artifact]-v[revision].[ext]") }
                metadataSources { artifact() }
                content { includeModule("com.yarnpkg", "yarn") }
            }
            ivy("https://github.com/WebAssembly/binaryen/releases/download") {
                name = "Binaryen Distributions"
                patternLayout { artifact("version_[revision]/binaryen-version_[revision]-[classifier].[ext]") }
                metadataSources { artifact() }
                content { includeModule("com.github.webassembly", "binaryen") }
            }
        }
    }
}

gradle.beforeProject {
    if (!localMavenValidation) {
        repositories {
            if (localMavenEnabled) mavenLocal()
            google()
            mavenCentral()
        }
    }
    buildscript.repositories {
        if (localMavenEnabled) mavenLocal()
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = providers.gradleProperty("project.name").get()

// Until the bridge and sibling crates are released, use sibling source builds.
val localPythonBridge = settingsDir.resolve("../kmpy-lang-bridge")
if (localPythonBridge.resolve("settings.gradle.kts").isFile) {
    includeBuild(localPythonBridge) {
        dependencySubstitution {
            substitute(module("io.github.kotlinmania:kmpy-lang-bridge")).using(project(":"))
        }
    }
}

val localTeamsCommon = settingsDir.resolve("../kmpy-msteams-common")
if (localTeamsCommon.resolve("settings.gradle.kts").isFile) {
    includeBuild(localTeamsCommon) {
        dependencySubstitution {
            substitute(module("io.github.kotlinmania:kmpy-msteams-common")).using(project(":"))
        }
    }
}

val localPyJwt = settingsDir.resolve("../kmpy-pyjwt")
if (localPyJwt.resolve("settings.gradle.kts").isFile) {
    includeBuild(localPyJwt) {
        dependencySubstitution {
            substitute(module("io.github.kotlinmania:kmpy-pyjwt")).using(project(":"))
        }
    }
}

val localTeamsCards = settingsDir.resolve("../kmpy-msteams-cards")
if (localTeamsCards.resolve("settings.gradle.kts").isFile) {
    includeBuild(localTeamsCards) {
        dependencySubstitution {
            substitute(module("io.github.kotlinmania:kmpy-msteams-cards")).using(project(":"))
        }
    }
}

val localTeamsApi = settingsDir.resolve("../kmpy-msteams-api")
if (localTeamsApi.resolve("settings.gradle.kts").isFile) {
    includeBuild(localTeamsApi) {
        dependencySubstitution {
            substitute(module("io.github.kotlinmania:kmpy-msteams-api")).using(project(":"))
        }
    }
}

val localHttpx2 = settingsDir.resolve("../kmpy-httpx2")
if (localHttpx2.resolve("settings.gradle.kts").isFile) {
    includeBuild(localHttpx2) {
        dependencySubstitution {
            substitute(module("io.github.kotlinmania:kmpy-httpx2")).using(project(":"))
        }
    }
}

val localPydantic = settingsDir.resolve("../kmpy-pydantic")
if (localPydantic.resolve("settings.gradle.kts").isFile) {
    includeBuild(localPydantic) {
        dependencySubstitution {
            substitute(module("io.github.kotlinmania:kmpy-pydantic")).using(project(":"))
        }
    }
}

val localOpentelemetryApi = settingsDir.resolve("../kmpy-opentelemetry-api")
if (localOpentelemetryApi.resolve("settings.gradle.kts").isFile) {
    includeBuild(localOpentelemetryApi) {
        dependencySubstitution {
            substitute(module("io.github.kotlinmania:kmpy-opentelemetry-api")).using(project(":"))
        }
    }
}
