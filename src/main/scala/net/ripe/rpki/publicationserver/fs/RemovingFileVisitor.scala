package net.ripe.rpki.publicationserver.fs

import net.ripe.rpki.publicationserver.Logging

import java.io.IOException
import java.nio.file._
import java.nio.file.attribute.{BasicFileAttributes, FileTime}
import org.slf4j.Logger

import scala.util.Try

class RemovingFileVisitor(deleteIt: Path => Boolean) extends SimpleFileVisitor[Path] with Logging {

  override def visitFileFailed(file: Path, exc: IOException): FileVisitResult = exc match {
    case _: NoSuchFileException =>
      FileVisitResult.CONTINUE
    case _ =>
      logger.error(s"Error visiting $file: ${exc.getMessage}")
      if (Files.isDirectory(file)) FileVisitResult.SKIP_SUBTREE
      else FileVisitResult.CONTINUE
  }

  override def visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult = {
    if (deleteIt(file)) {
      FSUtil.deleteWithGzipped(file, logger)
    }
    FileVisitResult.CONTINUE
  }
}

class RemoveAllVisitorExceptOneSession(sessionId: String, timestamp: FileTime) extends SimpleFileVisitor[Path] with Logging {

  override def visitFileFailed(file: Path, exc: IOException): FileVisitResult = exc match {    
    case _: NoSuchFileException => FileVisitResult.CONTINUE
    case _ => super.visitFileFailed(file, exc)
  }

  override def visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult = {
    if (file.toString.contains(sessionId) || file.toString.endsWith(Rrdp.notificationFilename))
      FileVisitResult.SKIP_SUBTREE
    else {
      if (FSUtil.isModifiedBefore(file, timestamp)) {
        FSUtil.deleteWithGzipped(file, logger)
      }
      FileVisitResult.CONTINUE
    }
  }

  override def postVisitDirectory(dir: Path, exc: IOException): FileVisitResult = {
    if (dir.toString.contains(sessionId))
      FileVisitResult.SKIP_SUBTREE
    else
      FileVisitResult.CONTINUE
  }
}

class RemoveEmptyDirectoriesVisitor() extends SimpleFileVisitor[Path] with Logging {
  override def postVisitDirectory(dir: Path, exc: IOException): FileVisitResult = {
    if (FSUtil.isEmptyDir(dir)) {
      logger.info(s"Removing directory $dir")
      Files.deleteIfExists(dir)
    }
    FileVisitResult.CONTINUE
  }
}

private object FSUtil {
  def isEmptyDir(dir: Path): Boolean = {
    val stream = Files.newDirectoryStream(dir)
    try {
      !stream.iterator().hasNext
    } finally {
      stream.close()
    }
  }

  // If the file is a gzipped file, use the modification time of the uncompressed file, if it exists.
  // If the uncompressed file does not exist, use the modification time of the gzipped file itself.  
  def isModifiedBefore(file: Path, timestamp: FileTime): Boolean = {
    val modified = Rrdp.uncompressed(file)
      .flatMap(f => Try(Files.getLastModifiedTime(f)).toOption)
      .getOrElse(Files.getLastModifiedTime(file))
    modified.compareTo(timestamp) <= 0
  }

  // Delete the file and, unless it is a gzipped file itself, its gzipped version as well
  def deleteWithGzipped(file: Path, logger: Logger): Unit = {
    logger.info(s"Removing $file")
    Files.deleteIfExists(file)
    if (Rrdp.uncompressed(file).isEmpty) {
      val gzipped = Rrdp.gzipped(file)
      if (Files.deleteIfExists(gzipped)) {
        logger.info(s"Removing $gzipped")
      }
    }
  }

  def isCreatedBefore(path: Path, timestamp: FileTime): Boolean = {
    Files.readAttributes(path, classOf[BasicFileAttributes]).creationTime.compareTo(timestamp) <= 0
  }
}
