plugins {
    id("instaloader.android.library")
    id("instaloader.hilt")
}

dependencies {
    api(project(":engine:api"))
    implementation(project(":core:common"))
    implementation(project(":core:python"))
}
