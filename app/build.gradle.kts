plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.gemi.viewer"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.gemi.viewer"
        minSdk = 28
        targetSdk = 35
        versionCode = (findProperty("vc") as String?)?.toInt() ?: 9
        versionName = (findProperty("vn") as String?) ?: "0.5.2"
        resValue("string", "update_api", "https://api.github.com/repos/tetomikubobim/Gemi_Viewer/releases/latest")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    buildTypes {
        // 디버그판은 실제 릴리스 대신 PC의 시험 서버를 본다 (adb reverse tcp:18081 tcp:18081)
        // 이름을 나눠 두어 기기에 깔린 릴리스판을 덮지 않는다
        debug { applicationIdSuffix = ".debug"; resValue("string", "update_api", "http://127.0.0.1:18081/repos/test/releases/latest") }
        release {
            // 최적화한 코드를 시험할 때 쓴다: -Psuffix=.debug
            applicationIdSuffix = findProperty("suffix") as String?
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 개인 설치용. 배포할 때는 전용 키로 바꾼다.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    lint { checkReleaseBuilds = false }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging { resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/versions/9/OSGI-INF/MANIFEST.MF") }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.01.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.github.omicronapps:7-Zip-JBinding-4Android:Release-16.02-2.03")
    implementation("me.zhanghai.android.libarchive:library:1.1.0")
    implementation("io.github.awxkee:jxl-coder:2.4.0")
    implementation("io.github.beyka:Android-TiffBitmapFactory:0.9.9.1")
    implementation("com.caverock:androidsvg-aar:1.4")
    implementation("com.github.penfeizhou.android.animation:apng:3.0.5")
    androidTestImplementation("org.tukaani:xz:1.10")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
}
