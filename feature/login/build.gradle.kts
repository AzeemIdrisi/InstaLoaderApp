plugins {
    id("instaloader.android.feature")
}

dependencies {
    implementation(project(":core:python"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
}
