package com.jarvis.assistant.creation.web3d

import com.jarvis.assistant.creation.skills.LicenseStatus

/**
 * Verified registry of 3D, WebGL, WebGPU, physics, motion choreography, and scroll libraries
 * with pinned npm/CDN versions and accurate license metadata.
 */
object Web3DEngineRegistry {

    data class WebLibrarySpec(
        val npmPackage: String,
        val pinnedVersion: String,
        val licenseSpdx: String,
        val licenseStatus: LicenseStatus,
        val category: String,
        val esmUrl: String,
        val licenseNotice: String = ""
    )

    val libraries: List<WebLibrarySpec> = listOf(
        WebLibrarySpec(
            npmPackage = "three",
            pinnedVersion = "0.187.0",
            licenseSpdx = "MIT",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "Core 3D / WebGL2 / WebGPU",
            esmUrl = "https://esm.sh/three@0.187.0"
        ),
        WebLibrarySpec(
            npmPackage = "@react-three/fiber",
            pinnedVersion = "9.8.2",
            licenseSpdx = "MIT",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "React Three.js Renderer",
            esmUrl = "https://esm.sh/@react-three/fiber@9.8.2"
        ),
        WebLibrarySpec(
            npmPackage = "@react-three/drei",
            pinnedVersion = "10.7.9",
            licenseSpdx = "MIT",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "R3F Helpers, Environment, Controls, Text",
            esmUrl = "https://esm.sh/@react-three/drei@10.7.9"
        ),
        WebLibrarySpec(
            npmPackage = "@babylonjs/core",
            pinnedVersion = "9.38.1",
            licenseSpdx = "Apache-2.0",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "Alternative PBR / WebGPU Engine",
            esmUrl = "https://esm.sh/@babylonjs/core@9.38.1"
        ),
        WebLibrarySpec(
            npmPackage = "gsap",
            pinnedVersion = "3.15.1",
            licenseSpdx = "GSAP-Standard",
            licenseStatus = LicenseStatus.STANDARD_NON_COMMERCIAL_CAVEAT,
            category = "ScrollTrigger & Timeline Animation",
            esmUrl = "https://esm.sh/gsap@3.15.1",
            licenseNotice = "GSAP Standard 'no charge' license applies (see https://gsap.com/standard-license); disclose notice in generated commercial README."
        ),
        WebLibrarySpec(
            npmPackage = "motion",
            pinnedVersion = "15.0.0",
            licenseSpdx = "MIT",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "UI Spring & Scroll Motion",
            esmUrl = "https://esm.sh/motion@15.0.0"
        ),
        WebLibrarySpec(
            npmPackage = "@theatre/core",
            pinnedVersion = "0.7.2",
            licenseSpdx = "Apache-2.0",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "Keyframe Choreography Timeline",
            esmUrl = "https://esm.sh/@theatre/core@0.7.2",
            licenseNotice = "Upstream release cadence slowed after 2024; pair with explicit disposal guards."
        ),
        WebLibrarySpec(
            npmPackage = "lenis",
            pinnedVersion = "1.3.30",
            licenseSpdx = "MIT",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "Smooth Scroll Sync",
            esmUrl = "https://esm.sh/lenis@1.3.30"
        ),
        WebLibrarySpec(
            npmPackage = "@react-three/rapier",
            pinnedVersion = "2.2.0",
            licenseSpdx = "MIT",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "WASM 3D Physics",
            esmUrl = "https://esm.sh/@react-three/rapier@2.2.0"
        ),
        WebLibrarySpec(
            npmPackage = "@react-three/postprocessing",
            pinnedVersion = "3.2.2",
            licenseSpdx = "MIT",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "Bloom, DoF, ToneMapping Pipeline",
            esmUrl = "https://esm.sh/@react-three/postprocessing@3.2.2"
        ),
        WebLibrarySpec(
            npmPackage = "p5",
            pinnedVersion = "2.4.0",
            licenseSpdx = "LGPL-2.1",
            licenseStatus = LicenseStatus.COPYLEFT_LGPL,
            category = "Generative Shader / Creative Canvas",
            esmUrl = "https://esm.sh/p5@2.4.0",
            licenseNotice = "LGPL-2.1 copyleft notice: keep p5 cleanly dynamically linked/attributed."
        ),
        WebLibrarySpec(
            npmPackage = "@google/model-viewer",
            pinnedVersion = "4.4.0",
            licenseSpdx = "Apache-2.0",
            licenseStatus = LicenseStatus.VERIFIED_PERMISSIVE,
            category = "AR / Interactive Product Viewer Web Component",
            esmUrl = "https://esm.sh/@google/model-viewer@4.4.0"
        )
    )

    fun find(npmPackage: String): WebLibrarySpec? =
        libraries.firstOrNull { it.npmPackage.equals(npmPackage.trim(), ignoreCase = true) }

    fun importMapJson(
        includeLenis: Boolean = false,
        includeMotion: Boolean = false,
        includeGsap: Boolean = false
    ): String {
        val entries = linkedMapOf(
            "three" to "https://esm.sh/three@0.187.0",
            "three/addons/" to "https://esm.sh/three@0.187.0/examples/jsm/"
        )
        if (includeLenis) entries["lenis"] = "https://esm.sh/lenis@1.3.30"
        if (includeMotion) entries["motion"] = "https://esm.sh/motion@15.0.0"
        if (includeGsap) entries["gsap"] = "https://esm.sh/gsap@3.15.1"
        val joined = entries.entries.joinToString(",\n    ") { "\"${it.key}\": \"${it.value}\"" }
        return "{\n  \"imports\": {\n    $joined\n  }\n}"
    }

    fun generateViteR3fPackageJson(
        projectName: String,
        includePhysics: Boolean = false,
        includePostprocessing: Boolean = false,
        includeLenis: Boolean = true,
        includeGsap: Boolean = false
    ): String {
        val safeName = projectName.lowercase().replace(Regex("[^a-z0-9-]"), "-").ifBlank { "jarvis-3d-site" }
        val deps = linkedMapOf(
            "react" to "^19.0.0",
            "react-dom" to "^19.0.0",
            "three" to "0.187.0",
            "@react-three/fiber" to "9.8.2",
            "@react-three/drei" to "10.7.9"
        )
        if (includePostprocessing) deps["@react-three/postprocessing"] = "3.2.2"
        if (includePhysics) deps["@react-three/rapier"] = "2.2.0"
        if (includeLenis) deps["lenis"] = "1.3.30"
        if (includeGsap) deps["gsap"] = "3.15.1"

        val depsStr = deps.entries.joinToString(",\n    ") { "\"${it.key}\": \"${it.value}\"" }
        return """{
  "name": "$safeName",
  "private": true,
  "version": "1.0.0",
  "type": "module",
  "scripts": {
    "dev": "vite",
    "build": "vite build",
    "preview": "vite preview"
  },
  "dependencies": {
    $depsStr
  },
  "devDependencies": {
    "vite": "^6.2.0",
    "@vitejs/plugin-react": "^4.3.4"
  }
}"""
    }
}
