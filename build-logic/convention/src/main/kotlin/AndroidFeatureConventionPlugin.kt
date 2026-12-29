import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/** A screen module: Android library + Compose + Hilt + the shared core modules. */
class AndroidFeatureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("instaloader.android.library")
        pluginManager.apply("instaloader.android.compose")
        pluginManager.apply("instaloader.hilt")

        dependencies {
            "implementation"(project(":core:model"))
            "implementation"(project(":core:common"))
            "implementation"(project(":core:designsystem"))
            "implementation"(project(":core:data"))
            "implementation"(libs.lib("androidx-lifecycle-viewmodel-compose"))
            "implementation"(libs.lib("androidx-hilt-lifecycle-viewmodel-compose"))
        }
    }
}
