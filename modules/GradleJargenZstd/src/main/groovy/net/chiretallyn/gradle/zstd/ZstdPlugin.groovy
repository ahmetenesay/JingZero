package net.chiretallyn.gradle.zstd

// ==============================================================================
// ZSTD PLUGIN ENTRY POINT
// ==============================================================================
// Registers the ZstdJarTask with the Gradle project and exposes extension
// configuration for compression level, supercompression mode, and output path.
//
// IMPORTANT: This plugin reads compiled classes and resources directly from
// build directories — NO ZIP intermediate archive. Single-pass direct zstd
// compression eliminates the "archive in archive" problem.
// ==============================================================================

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property

class ZstdPlugin implements Plugin<Project> {

    @Override
    void apply(Project project) {
        // Register the extension for configuration
        def extension = project.extensions.create('zstdJar', ZstdJarExtension)
        project.extensions.getByName('zstdJar') // type-safe access

        // Get the main source set output directories for direct file access
        // Uses project.sourceSets API which works with ForgeGradle
        def mainSourceSet = project.sourceSets.main
        def classesDirs = mainSourceSet.output.classesDirs
        def resourcesDir = mainSourceSet.output.resourcesDir
        
        // Register the ZstdJarTask for all compression levels (1-22)
        // Default task 'zstdJar' uses level 22 (ultra supercompression)
        project.tasks.register('zstdJar', ZstdJarTask) { task ->
            task.compressionLevel.set(extension.compressionLevel)
            task.superCompression.set(extension.superCompression)
            task.outputDirectory.set(extension.outputDirectory)
            task.archiveFileName.set(extension.archiveFileName)
            
            // Wire up direct directories — NO ZIP intermediate
            if (classesDirs != null && !classesDirs.isEmpty()) {
                task.classesDir.set(classesDirs.first())
            }
            if (resourcesDir != null && resourcesDir.exists()) {
                task.resourcesDir.set(resourcesDir)
            }
            
            // Add manifest if present
            if (extension.manifestContent.isPresent()) {
                task.manifestContent.set(extension.manifestContent)
            }
        }

        // Register convenience tasks for common compression levels:
        // zstdFast (level 3) — quick builds, ~50% ratio
        // zstdBalanced (level 9) — default zstd level, ~60% ratio
        // zstdUltra (level 19) — maximum standard compression, ~65% ratio
        // zstdSuper (level 22) — ultra supercompression, ~70% ratio
        def levels = [
            ['zstdFast', 3, false],
            ['zstdBalanced', 9, false],
            ['zstdUltra', 19, false],
            ['zstdSuper', 22, true]
        ]
        levels.each { name, level, sc ->
            project.tasks.register(name, ZstdJarTask) { task ->
                task.compressionLevel.set(level)
                task.superCompression.set(sc)
                task.outputDirectory.set(extension.outputDirectory)
                task.archiveFileName.set("${extension.archiveFileName.get()}-zstd${level}")
                
                // Wire up direct directories — NO ZIP intermediate
                if (classesDirs != null && !classesDirs.isEmpty()) {
                    task.classesDir.set(classesDirs.first())
                }
                if (resourcesDir != null && resourcesDir.exists()) {
                    task.resourcesDir.set(resourcesDir)
                }
                
                // Add manifest if present
                if (extension.manifestContent.isPresent()) {
                    task.manifestContent.set(extension.manifestContent)
                }
            }
        }

        println "[GradleJargenZstd] Zstd plugin applied to ${project.name} — tasks: zstdJar(22), zstdFast(3), zstdBalanced(9), zstdUltra(19), zstdSuper(22), zstdDist(-22 --ultra --long=31)"
        println "[GradleJargenZstd] Mode: Direct zstd compression (no ZIP intermediate)"
    }
}

// ==============================================================================
// EXTENSION — Configuration DSL
// ==============================================================================
class ZstdJarExtension {

    /** Zstd compression level: 1-22 (22 = ultra supercompression) */
    final Property<Integer> compressionLevel

    /** Enable chain-of-dictionaries multi-pass supercompression */
    final Property<Boolean> superCompression

    /** Output directory for the .jar file */
    final DirectoryProperty outputDirectory

    /** Output archive filename (without extension) */
    final Property<String> archiveFileName

    /** Optional manifest content */
    final Property<String> manifestContent

    ZstdJarExtension(Project project) {
        def objects = project.objects

        compressionLevel = objects.property(Integer).convention(22)
        superCompression = objects.property(Boolean).convention(true)
        outputDirectory = objects.directoryProperty().convention(project.layout.buildDirectory.dir('zstd'))
        archiveFileName = objects.property(String).convention("${project.name}-${project.version}")
        manifestContent = objects.property(String)
    }
}
