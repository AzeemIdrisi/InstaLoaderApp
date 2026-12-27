plugins {
    id("instaloader.android.library")
    id("instaloader.hilt")
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    // Only for SettingsRepository: the custom save folder is read from settings.
    implementation(project(":core:data"))
    implementation(libs.androidx.core.ktx)
}
