import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies

/** Android library defaults: SDK levels, Java 17, namespace derived from the module path. */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.library")

        extensions.configure<LibraryExtension> {
            namespace = "com.alphacorp.instaloader." +
                path.removePrefix(":").replace(':', '.').replace("-", "")
            compileSdk {
                version = release(COMPILE_SDK_MAJOR) { minorApiLevel = COMPILE_SDK_MINOR }
            }
            defaultConfig {
                minSdk = MIN_SDK
                consumerProguardFiles("consumer-rules.pro")
            }
            compileOptions {
                sourceCompatibility = JAVA_VERSION
                targetCompatibility = JAVA_VERSION
            }
        }

        dependencies {
            "implementation"(libs.lib("kotlinx-coroutines-android"))
            "testImplementation"(libs.lib("junit"))
            "testImplementation"(libs.lib("kotlinx-coroutines-test"))
        }
    }
}
