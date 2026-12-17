package net.ripe.rpki.publicationserver.fs

import java.nio.file.{AccessDeniedException, FileVisitResult, Files, NoSuchFileException, Path, Paths}
import java.util.UUID
import java.nio.file.attribute.{BasicFileAttributes, FileTime}
import net.ripe.rpki.publicationserver.PublicationServerBaseTest
import net.ripe.rpki.publicationserver.fs.RrdpRepositoryWriter.snapshotToDelete

class RemovingFileVisitorTest extends PublicationServerBaseTest {

  val someFilename = Paths.get("somename")
  val someTimestamp = FileTime.fromMillis(1)


  test("isCreatedBefore should return true for file older than timestamp") {
    val file = tempFile
    val subject = new RemovingFileVisitor(f =>
      f.getFileName == file.getFileName && snapshotToDelete(timestampAfter(file), 0)(f))

    FSUtil.isCreatedBefore(file, timestampAfter(file)) should be(true)
  }

  test("isCreatedBefore should return false for file yonger than timestamp") {
    val file = tempFile
    val subject = new RemovingFileVisitor(f =>
      f.getFileName == file.getFileName && snapshotToDelete(timestampBefore(file), 0)(f))

    FSUtil.isCreatedBefore(file, timestampBefore(file)) should be(false)
  }

  test("isEmptyDir should return true for empty dir") {
    val dir = tempDirectory
    FSUtil.isEmptyDir(dir) should be(true)
  }

  test("isEmptyDir should return false for non-empty dir") {
    val dir = tempDirectory
    Files.createFile(dir.resolve("filler")).toFile.deleteOnExit()
    FSUtil.isEmptyDir(dir) should be(false)
  }

  test("should not remove other old files") {
    val file = tempFile
    val subject = new RemovingFileVisitor(f =>
        f.getFileName == someFilename && snapshotToDelete(timestampAfter(file), 0)(f))

    subject.visitFile(file, Files.readAttributes(file, classOf[BasicFileAttributes])) should be(FileVisitResult.CONTINUE)

    Files.exists(file) should be(true)
  }

  test("should not remove old file in case it has passed serial number in it") {
    val file = {
      val directory = Files.createTempDirectory("test_remove_visitor")
      deleteOnExit(directory)

      Files.createDirectory(Paths.get(directory.toString, "1"))
      Files.createDirectory(Paths.get(directory.toString, "1", "snapshot.xml"))
    }
    val subject = new RemovingFileVisitor(f =>
        f.getFileName == file.getFileName && snapshotToDelete(timestampAfter(file), 1)(f))

    subject.visitFile(file, Files.readAttributes(file, classOf[BasicFileAttributes])) should be(FileVisitResult.CONTINUE)

    Files.exists(file) should be(true)
  }


  test("snapshotToDelete should select both the old snapshot and its gzipped version") {
    val serialDir = Files.createDirectory(tempDirectory.resolve("1"))
    val xml = Files.createFile(serialDir.resolve("snapshot-abc.xml"))
    val gz = Files.createFile(serialDir.resolve("snapshot-abc.xml.gz"))

    snapshotToDelete(timestampAfter(xml), latestSerial = 2)(xml) should be(true)
    snapshotToDelete(timestampAfter(gz), latestSerial = 2)(gz) should be(true)
  }

  test("snapshotToDelete should keep the gzipped snapshot of the latest serial") {
    val serialDir = Files.createDirectory(tempDirectory.resolve("2"))
    val xml = Files.createFile(serialDir.resolve("snapshot-abc.xml"))
    val gz = Files.createFile(serialDir.resolve("snapshot-abc.xml.gz"))

    snapshotToDelete(timestampAfter(xml), latestSerial = 2)(xml) should be(false)
    snapshotToDelete(timestampAfter(gz), latestSerial = 2)(gz) should be(false)
  }

  test("RemovingFileVisitor should remove the old gzipped snapshot") {
    val serialDir = Files.createDirectory(tempDirectory.resolve("1"))
    val xml = Files.createFile(serialDir.resolve("snapshot-abc.xml"))
    val gz = Files.createFile(serialDir.resolve("snapshot-abc.xml.gz"))
    val timestamp = timestampAfter(gz)

    Files.walkFileTree(serialDir, new RemovingFileVisitor(snapshotToDelete(timestamp, latestSerial = 2)))

    Files.exists(xml) should be(false)
    Files.exists(gz) should be(false)
  }

  test("RemovingFileVisitor should remove the gzipped version together with the selected file") {
    val dir = tempDirectory
    val xml = Files.createFile(dir.resolve("snapshot-abc.xml"))
    val gz = Files.createFile(dir.resolve("snapshot-abc.xml.gz"))

    // Only the .xml is selected; the .gz must go with it anyway
    val subject = new RemovingFileVisitor(_.getFileName.toString.endsWith(".xml"))
    subject.visitFile(xml, Files.readAttributes(xml, classOf[BasicFileAttributes])) should be(FileVisitResult.CONTINUE)

    Files.exists(xml) should be(false)
    Files.exists(gz) should be(false)
  }

  test("RemovingFileVisitor should not remove the uncompressed file when removing a gzipped one") {
    val dir = tempDirectory
    val xml = Files.createFile(dir.resolve("snapshot-abc.xml"))
    val gz = Files.createFile(dir.resolve("snapshot-abc.xml.gz"))

    Files.walkFileTree(dir, new RemovingFileVisitor(_.getFileName.toString.endsWith(".gz")))

    Files.exists(xml) should be(true)
    Files.exists(gz) should be(false)
  }

  test("RemoveAllVisitorExceptOneSession should remove the gzipped version together with the file") {
    val dir = tempDirectory
    val xml = Files.createFile(dir.resolve("snapshot-abc.xml"))
    val gz = Files.createFile(dir.resolve("snapshot-abc.xml.gz"))

    val subject = new RemoveAllVisitorExceptOneSession(UUID.randomUUID().toString, timestampAfter(gz))
    subject.visitFile(xml, Files.readAttributes(xml, classOf[BasicFileAttributes])) should be(FileVisitResult.CONTINUE)

    Files.exists(xml) should be(false)
    Files.exists(gz) should be(false)
  }

  test("isModifiedBefore should use the modification time of the uncompressed file for a gzipped file") {
    val dir = tempDirectory
    val xml = Files.createFile(dir.resolve("snapshot-abc.xml"))
    val gz = Files.createFile(dir.resolve("snapshot-abc.xml.gz"))
    val now = System.currentTimeMillis()
    Files.setLastModifiedTime(xml, FileTime.fromMillis(now - 10_000))
    Files.setLastModifiedTime(gz, FileTime.fromMillis(now - 9_000))
    val between = FileTime.fromMillis(now - 9_500)

    FSUtil.isModifiedBefore(gz, between) should be(true)
    FSUtil.isModifiedBefore(xml, between) should be(true)
  }

  test("isModifiedBefore should use the own modification time for an orphaned gzipped file") {
    val gz = Files.createFile(tempDirectory.resolve("snapshot-abc.xml.gz"))
    val now = System.currentTimeMillis()
    Files.setLastModifiedTime(gz, FileTime.fromMillis(now - 9_000))

    FSUtil.isModifiedBefore(gz, FileTime.fromMillis(now - 9_500)) should be(false)
    FSUtil.isModifiedBefore(gz, FileTime.fromMillis(now - 8_500)) should be(true)
  }

  def timestampAfter(file: Path): FileTime = {
    FileTime.from(Files.getLastModifiedTime(file).toInstant.plusSeconds(10))
  }

  def timestampBefore(file: Path): FileTime = {
    FileTime.from(Files.getLastModifiedTime(file).toInstant.minusSeconds(10))
  }

  def tempDirectory: Path = {
    val directory: Path = Files.createTempDirectory("test_remove_dir")
    deleteOnExit(directory)
    directory
  }

  def tempFile: Path = {
    val file: Path = Files.createTempFile("test_remove_file", "")
    deleteOnExit(file)
    file
  }

}
