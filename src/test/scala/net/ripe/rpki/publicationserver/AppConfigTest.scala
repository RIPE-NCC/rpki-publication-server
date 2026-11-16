package net.ripe.rpki.publicationserver

import com.typesafe.config.{Config, ConfigFactory}
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import java.util.zip.Deflater

class AppConfigTest extends AnyFunSuite with Matchers {

  private def configFrom(hocon: String): AppConfig = new AppConfig {
    private val config: Config = ConfigFactory.parseString(hocon)
    override def getConfig: Config = config
  }

  test("gzipConfig should use the defaults from reference.conf") {
    new AppConfig().gzipConfig should be(GzipConfig(enable = true, level = 9))
  }

  test("gzipConfig should read enable and level") {
    configFrom("rrdp.precompression.gzip { enable = false, level = 1 }").gzipConfig should be(GzipConfig(enable = false, level = 1))
    configFrom("rrdp.precompression.gzip { enable = true, level = 0 }").gzipConfig should be(GzipConfig(enable = true, level = 0))
  }

  test("gzipConfig should be disabled when not configured") {
    configFrom("").gzipConfig should be(GzipConfig(enable = false, level = Deflater.DEFAULT_COMPRESSION))
    configFrom("rrdp.precompression.gzip { level = 5 }").gzipConfig should be(GzipConfig(enable = false, level = 5))
  }

  test("gzipConfig should use the default compression level when the level is not configured") {
    configFrom("rrdp.precompression.gzip.enable = true").gzipConfig should be(GzipConfig(enable = true, level = Deflater.DEFAULT_COMPRESSION))
  }

  test("gzipConfig should reject an invalid compression level") {
    an[IllegalArgumentException] should be thrownBy configFrom("rrdp.precompression.gzip { enable = true, level = 10 }").gzipConfig
    an[IllegalArgumentException] should be thrownBy configFrom("rrdp.precompression.gzip { enable = true, level = -2 }").gzipConfig
  }

  test("serverAddress should be read from the config, or listen on all IPv6 addresses by default") {
    configFrom("server.address = \"0.0.0.0\"").serverAddress should be("0.0.0.0")
    configFrom("").serverAddress should be("::0")
  }

  test("getOr should only use the default when the path is not set") {
    val config = configFrom("a.b = 1")
    config.getOr("a.b", _.getInt(_), 42) should be(1)
    config.getOr("a.c", _.getInt(_), 42) should be(42)
    config.getOr("x.y.z", _.getInt(_), 42) should be(42)
  }

  test("validate should fail on an invalid compression level") {
    val config = configFrom(
      """minimum.snapshot.objects { enabled = false, count = 0 }
        |rrdp.precompression.gzip { enable = true, level = 42 }""".stripMargin)
    an[IllegalArgumentException] should be thrownBy AppConfig.validate(config)
  }
}
