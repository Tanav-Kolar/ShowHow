plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The product name lives here (and nowhere else in code). It feeds the app_name string resource.
val appName = "Showhow"

android {
    namespace = "app.showhow"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.showhow"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.0.1"
        resValue("string", "app_name", appName)
        val serverBaseUrl = (project.findProperty("showhow.serverBaseUrl") as? String) ?: "http://127.0.0.1:8000"
        buildConfigField("String", "SERVER_BASE_URL", "\"$serverBaseUrl\"")
        // The system shows this in Accessibility settings and cannot format it, so it is built here.
        // NEEDS CLARIFICATION: a translated copy will need a per-locale value.
        resValue(
            "string",
            "service_description",
            "$appName reads the screen only to point at what to tap. Nothing is stored or sent.",
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    androidResources {
        ignoreAssetsPattern = "README.md"
    }

    sourceSets {
        getByName("main") {
            assets.srcDirs("../../planner")
        }
    }

    testOptions {
        unitTests.all { testTask ->
            val isSanitizerReport = gradle.startParameter.taskNames.any { it.endsWith("sanitizerReport") }
            if (isSanitizerReport) {
                testTask.filter {
                    includeTestsMatching("app.showhow.SanitizerReportRunner")
                }
                val fixturesDirProp = (project.findProperty("fixturesDir") as? String) ?: "../../evals/fixtures"
                val reportsDirProp = (project.findProperty("reportsDir") as? String) ?: "../../evals/reports"
                testTask.systemProperty("showhow.fixturesDir", file(fixturesDirProp).absolutePath)
                testTask.systemProperty("showhow.reportsDir", file(reportsDirProp).absolutePath)
                testTask.outputs.upToDateWhen { false }
                testTask.testLogging {
                    showStandardStreams = true
                }
            } else {
                testTask.filter {
                    excludeTestsMatching("app.showhow.SanitizerReportRunner")
                }
            }
        }
    }
}

tasks.register("sanitizerReport") {
    group = "verification"
    description = "Runs the real Kotlin sanitizer over eval fixtures, writes HTML/MD reports, and fails on canary leaks."
    dependsOn("testDebugUnitTest")
}

dependencies {
    implementation(project(":core-contract"))
    implementation(project(":core-sanitizer"))
    implementation(project(":core-network"))
    implementation(project(":core-guidance"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
