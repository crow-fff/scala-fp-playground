package playground.app


import java.nio.file.{Files, Path, Paths}

import cats.MonadError
import cats.effect.{ExitCode, IOApp, IO}
import cats.syntax.all._
import playground._

object FileCopyApp extends IOApp {

  override def run(args: List[String]): IO[ExitCode] = {
    for {
      nb <- program[IO](args)
      _ <- putStrLn(s"$nb byte transferred")
    } yield ExitCode.Success
  }

  def getArgs[F[_]](args: List[String])(implicit F: MonadError[F, Throwable]): F[(String, String)] = {
    if (args.size != 2)
      F.raiseError(new IllegalArgumentException("expected exactly 2 arguments"))
    else
      F.pure((args(0), args(1)))
  }

  def program[F[_]](args: List[String])
                   (implicit F: cats.effect.Async[F]): F[Long] = {
    for {
      (src, tgt) <- getArgs[F](args)
      srcPath <- F.delay(Paths.get(src))
      tgtPath <- F.delay(Paths.get(tgt))
      bytesTransferred <- transfer[F](srcPath, tgtPath)
    } yield bytesTransferred
  }

  def transfer[F[_]](src: Path, tgt: Path, chunkSize: Int = 4096)
                    (implicit F: cats.effect.Async[F]): F[Long] = {
    val input = F.delay(Files.newInputStream(src))
    val output = F.delay(Files.newOutputStream(tgt))

    val reader = fs2.io.readInputStream[F](input, chunkSize)
    val writer = fs2.io.writeOutputStream[F](output)

    reader
      .through(writer)
      .compile
      .foldChunks(0L)((agg, c) => agg + c.size)
  }
}
