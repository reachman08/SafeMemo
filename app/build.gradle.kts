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
        versionCode = 16
        versionName = "1.5.3"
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

    // v1.5.0: 온디바이스(오프라인) KO↔JA↔EN 번역 — 메모 본문은 휴대폰 밖으로 나가지 않는다.
    // 언어 모델 파일만 처음 한 번 내려받는다(메모 내용 전송 없음).
    implementation("com.google.mlkit:translate:17.0.3")

    // 핵심 암호화/백업 로직은 순수 Kotlin(JVM)으로 작성해 JUnit 단위 테스트로 검증합니다.
    testImplementation("junit:junit:4.13.2")
}
