import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/** Hilt with KSP for an Android module. */
class HiltConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply(libs.plugin("ksp"))
        pluginManager.apply(libs.plugin("hilt"))

        dependencies {
            "implementation"(libs.lib("hilt-android"))
            "ksp"(libs.lib("hilt-compiler"))
            // Hilt ships a reader for older Kotlin metadata; it must match our Kotlin version.
            "ksp"(libs.lib("kotlin-metadata-jvm"))
        }
    }
}
