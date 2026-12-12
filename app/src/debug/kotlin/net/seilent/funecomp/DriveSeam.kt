package net.seilent.funecomp

import net.seilent.funecomp.drive.compDrive
import net.seilent.funecomp.ui.DriveParts

internal object DriveSeam {
    fun attach(parts: DriveParts): () -> Unit = compDrive(parts)
}
