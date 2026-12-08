package org.fuchss.matrix.tacit

enum class Flavor { PROD, DEV }

interface CommonBuildConfig {
    val version: String
    val flavor: Flavor
    val appName: String
    val appId: String
    val oAuth2ClientUrl: String
    val licenses: String
    val privacyInfoEnglish: String
    val privacyInfoGerman: String
    val imprintEnglish: String
    val imprintGerman: String
}

@Suppress("NO_ACTUAL_FOR_EXPECT") // This links to sources generated on demand
expect val BuildConfig: CommonBuildConfig