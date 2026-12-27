plugins {
    id("instaloader.android.feature")
}

dependencies {
    implementation(project(":engine:api"))
    implementation(project(":core:storage"))
    implementation(project(":download-service"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
}
