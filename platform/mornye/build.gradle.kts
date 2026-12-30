/*
 * Copyright 2026 Evergreenpro
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

plugins {
    id("lyricon.android.application")
    id("lyricon.yukihook")
}

android {
    namespace = "com.evergreenpro.mornyeprovider"

    defaultConfig {
        applicationId = "io.github.evergreenpro.mornyeprovider"
        versionCode = 3
        versionName = "3.0.0"
    }
}

dependencies {
    implementation(project(":common:base:extensions-android"))
    implementation(project(":common:codec:amkit"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.taglib)
}
