package playground.app

import cats.effect.{IO, IOApp, Concurrent, Sync}
import cats.syntax.all._
import fs2.Stream
import fs2.concurrent.Channel

import scala.concurrent.duration._

class Buffering[F[_]: Concurrent: Sync](q1: Channel[F, Int], q2: Channel[F, Int]) {

  def start: Stream[F, Unit] =
    Stream(
      Stream.range(0, 1000).covary[F].through(q1.sendAll),
      q1.stream.through(q2.sendAll),
      //.map won't work here as you're trying to map a pure value with a side effect. Use `evalMap` instead.
      q2.stream.evalMap(n => Sync[F].delay(println(s"Pulling out $n from Queue #2")))
    ).parJoin(3)
}

object CatsPlayground extends IOApp.Simple {

  def run: IO[Unit] = {
    val stream = for {
      q1 <- Stream.eval(Channel.bounded[IO, Int](1))
      q2 <- Stream.eval(Channel.bounded[IO, Int](100))
      bp = new Buffering[IO](q1, q2)
      _  <- Stream.sleep_[IO](5.seconds) concurrently bp.start.drain
    } yield ()
    stream.compile.drain
  }
}
