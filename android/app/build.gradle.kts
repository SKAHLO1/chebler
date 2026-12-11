fun prop(name: String, default: String): String =
    (project.findProperty(name) as String?) ?: System.getenv(name.uppercase().replace('.', '_')) ?: default

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "app.chebler"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.chebler1.devnet"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0-devnet"

        // Public endpoints only. No secrets are compiled into the APK.
        buildConfigField("String", "API_BASE_URL", "\"${prop("chebler.apiBaseUrl", "")}\"")
        buildConfigField("String", "FIREBASE_WEB_API_KEY", "\"${prop("chebler.firebaseWebApiKey", "")}\"")
        // Firebase client identifiers are public app identifiers, not secrets; empty disables push.
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"${prop("chebler.firebaseProjectId", "")}\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"${prop("chebler.firebaseAppId", "")}\"")
        buildConfigField("String", "FIREBASE_SENDER_ID", "\"${prop("chebler.firebaseSenderId", "")}\"")
        // OAuth "Web client" ID from Firebase Authentication > Google. Public; empty hides Google sign-in.
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${prop("chebler.googleWebClientId", "")}\"")
        buildConfigField("String", "SOLANA_RPC_URL", "\"${prop("chebler.rpcUrl", "https://api.devnet.solana.com")}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.multimult)
    implementation(libs.seeker.connect)
    implementation(libs.seeker.connect.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.firebase.messaging)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
