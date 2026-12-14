plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }

    android {
        namespace = "com.moperator.shared"
        compileSdk = 37
        minSdk = 29
        androidResources { enable = true }
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
        // The same FFmpeg AAC/H.264 decoders as Android (tools/aac-decoder/build_ios.py).
        target.compilations.getByName("main").cinterops.create("ffmpeg") {
            defFile(project.file("src/nativeInterop/cinterop/ffmpeg.def"))
            includeDirs(project.file("native"))
            extraOpts("-libraryPath", project.file("native/${target.name}").path)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.compose.runtime:runtime:1.12.2")
            implementation("org.jetbrains.compose.foundation:foundation:1.12.2")
            implementation("org.jetbrains.compose.ui:ui:1.12.2")
            implementation("org.jetbrains.compose.components:components-resources:1.12.2")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
        }
        androidMain.dependencies {
            implementation("com.google.ai.edge.litert:litert:1.4.2")
            implementation("androidx.core:core-ktx:1.19.0")
            implementation("androidx.activity:activity-compose:1.13.0")
            implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
        }
    }
}

compose.resources {
    packageOfResClass = "com.moperator.res"
    publicResClass = true
}
