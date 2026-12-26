plugins {
    id("instaloader.android.library")
    id("instaloader.hilt")
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    implementation(libs.androidx.core.ktx)
}
