package playground.lib

import java.nio.charset.StandardCharsets

import cats.effect._
import cats.effect.std._
import cats.syntax.all._
import fs2.io.net.{Socket, Network}
import fs2.{text, Pipe, Stream, Chunk}
import playground.log.Log
import com.comcast.ip4s._

class EchoServer[F[_]: Async : Network : Log] private
                (port: Int)
                (stopFlag: Deferred[F, Unit],
                 semaphore: Semaphore[F]) extends Server[F] {

  def serve: F[Unit] = {
    val startListening = Network[F].server(port = Some(Port.fromInt(port).get))
      .evalMap { client =>
        connectionHandler(client, semaphore)
      }
      .compile
      .drain

    for {
      _ <- Log[F].info(s"Starting the server on port $port")
      listenerFiber <- Async[F].start(startListening)
      stoppingFiber <- Async[F].start(stopFlag.get *> listenerFiber.cancel)
      _ <- Async[F].guaranteeCase(
        Async[F].race(listenerFiber.join, stoppingFiber.join)
      )(_ => Log[F].info(s"Shutting down the server"))
    } yield ()
  }

  def connectionHandler(socket: Socket[F],
                        semaphore: Semaphore[F]): F[Fiber[F, Throwable, Unit]] = {
    Async[F].start(
      Resource.make(semaphore.tryAcquire) { acquired =>
        Async[F].whenA(acquired)(semaphore.release)
      }.use { acquired =>
        for {
          _ <- if (acquired) {
            startSession(socket)
          } else for {
            addr <- socket.remoteAddress
            _ <- Log[F].info(s"Dropping client $addr")
            message = "Too many connections\n"
            _ <- socket.write(Chunk.array(message.getBytes(StandardCharsets.US_ASCII)))
          } yield ()
        } yield ()
      }
    )
  }

  def startSession(socket: Socket[F]): F[Unit] = {
    val in = socket.reads.through(stringReader)

    val out: Pipe[F, String, Unit] =
      _.through(stringWriter)
        .through(socket.writes)

    for {
      addr <- socket.remoteAddress
      _ <- Log[F].info(s"New client $addr")
      _ <- Async[F].guaranteeCase(session(in, out)) {
        _ => Log[F].info(s"Client $addr disconnected")
      }
    } yield ()
  }

  def session(in: Stream[F, String], out: Pipe[F, String, Unit]): F[Unit] = {
    val interrupter = Stream.eval(stopFlag.get)
      .map(_ => "Shutting down the server")

    val reads = in
      .takeThrough(_.nonEmpty)
      .takeThrough(_ != "shutdown")

    val writes: Pipe[F, String, Unit] =
      _.flatMap {
        case "" => Stream.emit("Good bye!")
        case "shutdown" =>
          Stream.exec(stopFlag.complete(()).void)
        case s => Stream.emit(s"Unknown command: $s")
      }
        .mergeHaltBoth(interrupter)
        .through(out)

    reads.through(writes).compile.drain
  }

  def stringReader: Pipe[F, Byte, String] =
    _.through(text.utf8.decode)
      .through(text.lines)

  def stringWriter: Pipe[F, String, Byte] = {
    _.flatMap(s => Stream.chunk(Chunk.array(s.getBytes(StandardCharsets.US_ASCII)))
      .append(Stream.emit('\n'.toByte))
    )
  }
}

object EchoServer {
  def applyF[F[_]: Async : Network : Log]
           (port: Int,
            maxConnections: Int): F[Server[F]] = for {
    stopFlag <- Deferred[F, Unit]
    semaphore <- Semaphore[F](maxConnections.toLong)
  } yield new EchoServer[F](port)(stopFlag, semaphore)
}
