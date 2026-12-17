package net.ripe.rpki.publicationserver.fs

import net.ripe.rpki.publicationserver.PublicationServerBaseTest

import java.nio.file.attribute.FileTime
import java.nio.file.{Files, Path, Paths}
import java.util.UUID
import scala.util.Random

class RrdpRepositoryWriterTest extends PublicationServerBaseTest {

  lazy val subject = new RrdpRepositoryWriter

  lazy val rootDir = Files.createTempDirectory("test_rrdp_writer")
  deleteOnExit(rootDir)

  private val objectStore = createPgStore

  before{
    objectStore.clear()
  }

  test("should delete old snapshots") {
    val timestamp = System.currentTimeMillis()
    val repoFiles = setupTestRepo(timestamp)
    val deleteTimestamp = timestamp - 5000
    val (toDelete, toKeep) = repoFiles.partition(f => Rrdp.isSnapshot(f) && mtimeIsBefore(f, deleteTimestamp))
    assume(toDelete.nonEmpty)
    assume(toKeep.nonEmpty)
    assume(toDelete.exists(_.getFileName.toString.endsWith(".xml.gz")))

    subject.deleteSnapshotsOlderThan(rootDir, FileTime.fromMillis(deleteTimestamp), 0)

    toDelete.filter(Files.exists(_)) shouldBe empty
    toKeep.filter(Files.notExists(_)) shouldBe empty
    orphanedGzippedFiles(rootDir) shouldBe empty
  }

  test("should delete deltas") {
    val (sessionId, serials) = setupDeltas()
    subject.deleteDeltas(rootDir, sessionId, serials.toSet)

    serials.filter { serial =>
      val dir = rootDir.resolve(sessionId.toString).resolve(serial.toString)
      Files.exists(dir.resolve("delta-1.xml")) || Files.exists(dir.resolve("delta-1.xml.gz"))
    } shouldBe empty
    gzippedFilesUnder(rootDir.resolve(sessionId.toString)) shouldBe empty
  }
  
  // Gzipped (.xml.gz) files must always be removed together with the .xml file
  test("deleteSnapshotsOlderThan should delete gzipped snapshots together with the XML ones") {
    val root = freshRepoRoot()
    val sessionDir = Files.createDirectory(root.resolve(UUID.randomUUID().toString))
    val now = System.currentTimeMillis()
    val old = FileTime.fromMillis(now - 60_000)
    val recent = FileTime.fromMillis(now)
    val latestSerial = 5L

    val oldSerials = Seq(1L, 2L, 3L)
    val oldSnapshots = oldSerials.map(s => createWithGzipped(serialDir(sessionDir, s), "snapshot-1.xml", old))
    val recentSnapshot = createWithGzipped(serialDir(sessionDir, 4), "snapshot-1.xml", recent)
    // The latest serial is old enough, but must be kept since it's the current snapshot
    val latestSnapshot = createWithGzipped(serialDir(sessionDir, latestSerial), "snapshot-1.xml", old)
    val deltas = (2L to latestSerial).map(s => createWithGzipped(serialDir(sessionDir, s), "delta-1.xml", old))

    subject.deleteSnapshotsOlderThan(root, FileTime.fromMillis(now - 30_000), latestSerial)

    oldSnapshots.flatMap(pairToSeq).filter(Files.exists(_)) shouldBe empty
    (Seq(recentSnapshot, latestSnapshot) ++ deltas).flatMap(pairToSeq).filter(Files.notExists(_)) shouldBe empty
    orphanedGzippedFiles(root) shouldBe empty
  }

  private val splitTimestampCases = Seq(
    ("the gzipped one is written later", -10_000L, -9_000L, false),
    ("the gzipped one is older", -9_000L, -10_000L, true))

  splitTimestampCases.foreach { case (description, xmlAge, gzAge, expectedToExist) =>
    test(s"deleteSnapshotsOlderThan should treat a snapshot and its gzipped version as a pair when $description") {
      val root = freshRepoRoot()
      val sessionDir = Files.createDirectory(root.resolve(UUID.randomUUID().toString))
      val now = System.currentTimeMillis()
      val (xml, gz) = createXmlAndGzipped(serialDir(sessionDir, 1), "snapshot-1.xml", now + xmlAge, now + gzAge)

      subject.deleteSnapshotsOlderThan(root, FileTime.fromMillis(now - 9_500), latestSerial = 2)

      Files.exists(xml) should be(expectedToExist)
      Files.exists(gz) should be(expectedToExist)
    }

    test(s"deleteSessionsOlderThanExceptForOne should treat a file and its gzipped version as a pair when $description") {
      val root = freshRepoRoot()
      val otherSessionDir = Files.createDirectory(root.resolve(UUID.randomUUID().toString))
      val now = System.currentTimeMillis()
      val (xml, gz) = createXmlAndGzipped(serialDir(otherSessionDir, 1), "snapshot-1.xml", now + xmlAge, now + gzAge)

      subject.deleteSessionsOlderThanExceptForOne(root, FileTime.fromMillis(now - 9_500), UUID.randomUUID())

      Files.exists(xml) should be(expectedToExist)
      Files.exists(gz) should be(expectedToExist)
    }
  }

  test("deleteSnapshotsOlderThan should delete old orphaned gzipped snapshots") {
    val root = freshRepoRoot()
    val sessionDir = Files.createDirectory(root.resolve(UUID.randomUUID().toString))
    val now = System.currentTimeMillis()

    val orphan = Files.createFile(serialDir(sessionDir, 1).resolve("snapshot-1.xml.gz"))
    Files.setLastModifiedTime(orphan, FileTime.fromMillis(now - 60_000))

    subject.deleteSnapshotsOlderThan(root, FileTime.fromMillis(now - 30_000), latestSerial = 2)

    Files.exists(orphan) should be(false)
  }

  test("deleteDeltas should delete gzipped deltas and the then empty serial directories") {
    val root = freshRepoRoot()
    val sessionId = UUID.randomUUID()
    val sessionDir = Files.createDirectory(root.resolve(sessionId.toString))
    val serials = (1L to 5L).toList
    val deltas = serials.map(s => createWithGzipped(serialDir(sessionDir, s), "delta-1.xml", FileTime.fromMillis(System.currentTimeMillis())))

    subject.deleteDeltas(root, sessionId, serials.toSet)

    deltas.flatMap(pairToSeq).filter(Files.exists(_)) shouldBe empty
    serials.filter(s => Files.exists(sessionDir.resolve(s.toString))) shouldBe empty
    gzippedFilesUnder(root) shouldBe empty
  }

  test("deleteDeltas should keep snapshots and their gzipped versions") {
    val root = freshRepoRoot()
    val sessionId = UUID.randomUUID()
    val sessionDir = Files.createDirectory(root.resolve(sessionId.toString))
    val now = FileTime.fromMillis(System.currentTimeMillis())

    val dir = serialDir(sessionDir, 3)
    val delta = createWithGzipped(dir, "delta-1.xml", now)
    val snapshot = createWithGzipped(dir, "snapshot-1.xml", now)

    subject.deleteDelta(root, sessionId, 3)

    pairToSeq(delta).filter(Files.exists(_)) shouldBe empty
    pairToSeq(snapshot).filter(Files.notExists(_)) shouldBe empty
    orphanedGzippedFiles(root) shouldBe empty
  }

  test("deleteTooOldSerials should delete gzipped files in too old serial directories") {
    val root = freshRepoRoot()
    val sessionId = UUID.randomUUID()
    val sessionDir = Files.createDirectory(root.resolve(sessionId.toString))
    val now = FileTime.fromMillis(System.currentTimeMillis())
    val cutOffSerial = 3L

    val bySerial = (1L to 5L).map { s =>
      val dir = serialDir(sessionDir, s)
      s -> (pairToSeq(createWithGzipped(dir, "snapshot-1.xml", now)) ++ pairToSeq(createWithGzipped(dir, "delta-1.xml", now)))
    }.toMap
    // Left-over temporary file of an interrupted gzip
    val tmpGz = Files.createFile(sessionDir.resolve("1").resolve("snapshot-2.xml.tmp.gz"))

    subject.deleteTooOldSerials(root, sessionId, cutOffSerial)
    subject.deleteEmptyDirectories(root)

    bySerial.filter(_._1 <= cutOffSerial).values.flatten.filter(Files.exists(_)) shouldBe empty
    bySerial.filter(_._1 > cutOffSerial).values.flatten.filter(Files.notExists(_)) shouldBe empty
    Files.exists(tmpGz) should be(false)
    (1L to cutOffSerial).filter(s => Files.exists(sessionDir.resolve(s.toString))) shouldBe empty
    orphanedGzippedFiles(root) shouldBe empty
  }

  test("deleteSessionsOlderThanExceptForOne should delete gzipped files of other sessions") {
    val root = freshRepoRoot()
    val currentSession = UUID.randomUUID()
    val otherSessions = Seq(UUID.randomUUID(), UUID.randomUUID())
    val now = System.currentTimeMillis()
    val old = FileTime.fromMillis(now - 60_000)

    val otherFiles = otherSessions.flatMap { session =>
      val sessionDir = Files.createDirectory(root.resolve(session.toString))
      (1L to 3L).flatMap { s =>
        val dir = serialDir(sessionDir, s)
        pairToSeq(createWithGzipped(dir, "snapshot-1.xml", old)) ++ pairToSeq(createWithGzipped(dir, "delta-1.xml", old))
      }
    }
    val currentSessionDir = Files.createDirectory(root.resolve(currentSession.toString))
    val currentFiles = (1L to 3L).flatMap { s =>
      val dir = serialDir(currentSessionDir, s)
      pairToSeq(createWithGzipped(dir, "snapshot-1.xml", old)) ++ pairToSeq(createWithGzipped(dir, "delta-1.xml", old))
    }
    val notification = Files.createFile(root.resolve(Rrdp.notificationFilename))
    Files.setLastModifiedTime(notification, old)

    subject.deleteSessionsOlderThanExceptForOne(root, FileTime.fromMillis(now - 30_000), currentSession)
    subject.deleteEmptyDirectories(root)

    otherFiles.filter(Files.exists(_)) shouldBe empty
    otherSessions.filter(s => Files.exists(root.resolve(s.toString))) shouldBe empty
    currentFiles.filter(Files.notExists(_)) shouldBe empty
    Files.exists(notification) should be(true)
    orphanedGzippedFiles(root) shouldBe empty
  }

  private def freshRepoRoot(): Path = {
    val dir = Files.createTempDirectory("test_rrdp_writer_gz")
    deleteOnExit(dir)
    dir
  }

  private def serialDir(sessionDir: Path, serial: Long): Path =
    Files.createDirectories(sessionDir.resolve(serial.toString))

  // Create an (empty) .xml file and its .xml.gz sibling with the same modification time
  private def createWithGzipped(dir: Path, fileName: String, mtime: FileTime): (Path, Path) = {
    val xml = Files.createFile(dir.resolve(fileName))
    val gz = Files.createFile(dir.resolve(fileName + ".gz"))
    Files.setLastModifiedTime(xml, mtime)
    Files.setLastModifiedTime(gz, mtime)
    (xml, gz)
  }

  private def createXmlAndGzipped(dir: Path, fileName: String, xmlMtime: Long, gzMtime: Long): (Path, Path) = {
    val (xml, gz) = createWithGzipped(dir, fileName, FileTime.fromMillis(xmlMtime))
    Files.setLastModifiedTime(gz, FileTime.fromMillis(gzMtime))
    (xml, gz)
  }

  private def pairToSeq(pair: (Path, Path)): Seq[Path] = Seq(pair._1, pair._2)

  def setupTestRepo(timestamp: Long): Seq[Path] = {
    (for {
      sessionDir <- (1 to 10).map(_ => Files.createTempDirectory(rootDir, "session"))
      serialDir <- (1 to 10).map(_ => Files.createTempDirectory(sessionDir, "serial"))
    } yield {
      val fileTime: FileTime = FileTime.fromMillis(timestamp - Random.nextInt(10 * 1000))
      val delta = createWithGzipped(serialDir, "delta-1.xml", fileTime)
      val snapshot = createWithGzipped(serialDir, "snapshot-1.xml", fileTime)
      pairToSeq(delta) ++ pairToSeq(snapshot)
    }).flatten :+ Files.createFile(rootDir.resolve("notification.xml"))
  }

  def setupDeltas(): (UUID, List[Long]) = {
    val sessionId = UUID.randomUUID()
    val sessionDir = Files.createDirectory(rootDir.resolve(sessionId.toString))
    val serials = 1L to 10L
    serials.foreach { serial =>
      val serialDir = Files.createDirectory(sessionDir.resolve(serial.toString))
      Files.createFile(serialDir.resolve("delta-1.xml"))
      Files.createFile(serialDir.resolve("delta-1.xml.gz"))
    }
    (sessionId, serials.toList)
  }

  def mtimeIsBefore(f: Path, deleteTimestamp: Long): Boolean = {
    Files.getLastModifiedTime(f).toMillis <= deleteTimestamp
  }
}
