//> using scala 3.9.0
//> using dep org.typelevel::cats-effect:3.7.1

// Running: `scala run CE3FibersDump.scala -- ../../examples/dumps/01-endless-list-grow/ce3_fibers.hprof`

import cats.effect._
import cats.effect.unsafe.implicits.global
import com.sun.management.HotSpotDiagnosticMXBean
import java.lang.management.ManagementFactory
import scala.concurrent.duration._

object CE3FibersDump:
  @volatile var held: List[FiberIO[Unit]] = Nil

  def main(args: Array[String]): Unit =
    val out = args.headOption.getOrElse("ce3_fibers.hprof")

    val spin: IO[Unit] = IO {
      var x = 0L
      while (true) x += 1
    }

    val succeeded = IO.unit.start.unsafeRunSync()
    val errored = IO.raiseError(new NotImplementedError).void.start.unsafeRunSync()
    val canceled = IO.never[Unit].start.unsafeRunSync()
    canceled.cancel.unsafeRunSync()
    val program: IO[Unit] = for {
      gate <- Deferred[IO, Unit]
      deferred <- gate.get.start
      sleeping <- IO.sleep(Duration.Inf).start
      never <- IO.never[Unit].start
      running <- spin.start
      finalizing <- IO.sleep(Duration.Inf).onCancel(IO.sleep(5.seconds)).start
      _ <- finalizing.cancel.start.void
      _ <- IO { held = List(deferred, sleeping, never, running, canceled, finalizing, succeeded, errored) }
      _ <- IO.sleep(2.seconds)
      _ <- IO { dumpHeap(out) }
      _ <- IO.println(s"dumped to $out; held=${held.size}")
    } yield ()

    program.unsafeRunSync()
    Thread.sleep(2000)

  private def dumpHeap(path: String): Unit =
    val mx = ManagementFactory.newPlatformMXBeanProxy(
      ManagementFactory.getPlatformMBeanServer,
      "com.sun.management:type=HotSpotDiagnostic",
      classOf[HotSpotDiagnosticMXBean]
    )
    mx.dumpHeap(path, true)
