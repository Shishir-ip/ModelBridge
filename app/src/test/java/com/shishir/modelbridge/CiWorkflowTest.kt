package com.shishir.modelbridge

import com.shishir.modelbridge.core.GitHubBuild
import org.junit.Assert.*
import org.junit.Test

class CiWorkflowTest {

    @Test
    fun workflowAvoidsBrokenSetupAndroidAction() {
        // android-actions/setup-android installs the deprecated 'tools' SDK package
        // that Google removed — it fails on every run. The managed pipeline must not use it.
        assertFalse(GitHubBuild.WORKFLOW_YAML.contains("setup-android"))
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("ubuntu-latest"))
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("--licenses"))
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("assembleRelease"))
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("upload-artifact"))
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("workflow_dispatch"))
    }

    @Test
    fun workflowShellVarsAreRealDollarSigns() {
        // Kotlin raw-string escapes must have been resolved: the YAML needs literal $
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("\$ANDROID_HOME"))
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("\$PWD/ci.keystore"))
        assertFalse(GitHubBuild.WORKFLOW_YAML.contains("\${'$'}"))
    }
}