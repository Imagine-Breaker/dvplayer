plugins {
    id("dvplayer.android.library")
    id("dvplayer.android.compose")
}

android {
    namespace = "com.dvplayer.design"
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    // api：DvGlassSurface 的参数就是库里的 Backdrop 类型，各端模块要用它录
    // 取景层（layerBackdrop），必须能看见这些类型。
    api(libs.kyant.backdrop)

    testImplementation(libs.junit)
}
