plugins {
    id("instaloader.android.feature")
}

dependencies {
    implementation(project(":core:storage"))
    implementation(project(":download-service"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.paging.compose)
    implementation(libs.coil.compose)
}
