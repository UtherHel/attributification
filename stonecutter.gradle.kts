import me.modmuss50.mpp.ReleaseType

plugins {
    id("net.neoforged.moddev") version "2.0.148" apply false
    id("net.neoforged.moddev.legacyforge") version "2.0.148" apply false
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
    id("co.uzzu.dotenv.gradle") version "4.0.0"
}

stonecutter active "1.21.1-fabric"

// See https://stonecutter.kikugie.dev/wiki/config/params
stonecutter parameters {
    val (version, loader) = current.project.split('-', limit = 2)

    // Makes version- and loader-specific properties apply from `stonecutter.properties.toml`
    properties {
        tags(version, loader)
    }

    // Adds constants to Stonecutter comments (i.e. for `//? if fabric {...`)
    constants {
        match(loader, "fabric", "neoforge", "forge")
    }

    swaps["mod_version"] = "\"${properties["mod.version"]}\";"
    swaps["minecraft"] = "\"${current.version}\";"

    replacements {
        string(current.parsed >= "1.21.11") {
            replace("ResourceLocation", "Identifier")
        }

        string(current.parsed >= "26.1") {
            replace("classTweaker v2 named", "classTweaker v2 official")
        }
    }
}

// README.md reaches the Modrinth page from one version only (build.*.gradle.kts): it has to be a real version
val descriptionVariant: String = sc.properties["publish.modrinth_description_variant"]
if (sc.properties.getAs<Boolean>("publish.modrinth") && subprojects.none { it.name == descriptionVariant }) {
    throw GradleException("publish.modrinth_description_variant = \"$descriptionVariant\" is not one of the versions")
}

publishMods {
    val token: String? = env.fetchOrNull("GITHUB_TOKEN")
    // publish.dry_run is on in the repository; -Ppublish.real=true makes a real run (see stonecutter.properties.toml)
    val realRun: Boolean = providers.gradleProperty("publish.real").orNull == "true"
    dryRun = token == null || (!realRun && sc.properties.getAs<Boolean>("publish.dry_run"))

    type = ReleaseType.STABLE
    version = sc.properties["mod.version"]
    displayName = "${sc.properties["mod.name"]} ${sc.properties["mod.version"]}"
    changelog = providers.fileContents(layout.projectDirectory.file("CHANGELOG-latest.md")).asText

    // The GitHub release only with publish.github on: without it no release is made, even when GITHUB_TOKEN is set
    if (sc.properties.getAs<Boolean>("publish.github")) github {
        accessToken = token
        repository = "UtherHel/attributification"
        commitish = "main"
        tagName = "v${sc.properties["mod.version"]}"
        allowEmptyFiles = true
    }
}

stonecutter tasks {
    order("publishModrinth")
    order("publishCurseforge")
}
