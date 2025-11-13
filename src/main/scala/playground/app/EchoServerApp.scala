package playground.app

import cats.effect._
import playground.lib.EchoServer
import playground.log.Log

object EchoServerApp extends IOApp.Simple {
  implicit val log: Log[IO] = Log.stdout[IO]

  def run: IO[Unit] = {
    for {
      server <- EchoServer.applyF[IO](port = 8080, maxConnections = 2)
      _ <- server.serve
    } yield ()
  }

}
