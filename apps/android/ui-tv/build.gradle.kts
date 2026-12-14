plugins {
    id("dvplayer.android.library")
    id("dvplayer.android.compose")
}

android {
    namespace = "com.dvplayer.ui.tv"
}

dependencies {
    implementation(project(":data"))
    implementation(project(":design"))
    implementation(project(":core"))
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    // tv-material 只用到一个 Text 符号，换 material3 同名组件，少一个依赖面。
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    // 源管理的纯逻辑（本地目录校验、类型口径）在 JVM 上直接测。
    testImplementation(libs.junit)
}
