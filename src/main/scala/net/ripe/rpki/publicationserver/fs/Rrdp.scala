package net.ripe.rpki.publicationserver.fs

import java.nio.file.Path

object Rrdp {
  val notificationFilename = "notification.xml"

  def deltaFileNameWithExtra(s: String) = s"delta-$s.xml"
  def snapshotFileNameWithExtra(s: String) = s"snapshot-$s.xml"

  val gzipSuffix = ".gz"

  def gzipped(f: Path): Path = f.resolveSibling(f.getFileName.toString + gzipSuffix)

  def uncompressed(f: Path): Option[Path] = {
    val localName = f.getFileName.toString
    if (localName.endsWith(gzipSuffix)) Some(f.resolveSibling(localName.stripSuffix(gzipSuffix)))
    else None
  }

  def isSnapshot(f: Path): Boolean = isSpecificOrCompressedXml(f, "snapshot")
  def isDelta(f: Path): Boolean =  isSpecificOrCompressedXml(f, "delta")

  private def isSpecificOrCompressedXml(f: Path, prefix: String) = {
    val localName = f.getFileName.toString
    localName.startsWith(prefix + "-") && (localName.endsWith(".xml") || localName.endsWith(".xml" + gzipSuffix))
  }
}
