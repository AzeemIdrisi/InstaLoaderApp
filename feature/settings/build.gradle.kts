plugins {
    id("instaloader.android.feature")
}

dependencies {
    implementation(project(":engine:api"))
    implementation(project(":core:storage"))
    implementation(project(":core:python"))
    implementation(project(":download-service"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
}
