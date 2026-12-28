plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jihoon.safememo"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jihoon.safememo"
        minSdk = 33
        targetSdk = 35
        versionCode = 11
        versionName = "1.4.6"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // 생체 인증(지문/얼굴) 프롬프트: 플랫폼 BiometricPrompt 는 SDK 에서 숨겨져 있어
    // AndroidX Biometric 이 필요합니다. (메모·사진 데이터는 어떤 외부 서버로도 가지 않음)
    implementation("androidx.biometric:biometric:1.1.0")

    // 핵심 암호화/백업 로직은 순수 Kotlin(JVM)으로 작성해 JUnit 단위 테스트로 검증합니다.
    testImplementation("junit:junit:4.13.2")
}
