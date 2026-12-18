package tasks.company

import config.TaskConfiguration
import models.company.Company
import orchestrators.AlbertOrchestrator
import org.apache.pekko.actor.ActorSystem
import org.specs2.concurrent.ExecutionEnv
import org.specs2.matcher.FutureMatchers
import org.specs2.mock.Mockito
import org.specs2.mutable
import services.AlbertService.AlbertError
import utils.CompanyRepositoryMock
import utils.Fixtures
import utils.TaskRepositoryMock

import java.time.OffsetDateTime
import java.util.UUID
import scala.collection.mutable.{Map => MutableMap}
import scala.concurrent.Future

class CompanyAlbertLabelTaskSpec(implicit ee: ExecutionEnv)
    extends mutable.Specification
    with Mockito
    with FutureMatchers {

  private def genCompanies(n: Int): List[Company] =
    List.fill(n)(Fixtures.genCompany.sample.get.copy(albertActivityLabel = Some("old"), albertUpdateDate = None))

  private def buildTask(companies: List[Company], orchestrator: AlbertOrchestrator) = {
    val database = MutableMap.from(companies.map(c => c.id -> c))
    val repository = new CompanyRepositoryMock(database) {
      override def findWithOutdatedAlbertActivityLabel(outdatedCutoffDate: OffsetDateTime, limit: Int) =
        Future.successful(companies)
    }
    val task = new CompanyAlbertLabelTask(
      mock[ActorSystem],
      mock[TaskConfiguration],
      repository,
      orchestrator,
      new TaskRepositoryMock()
    )
    (task, database: MutableMap[UUID, Company])
  }

  "CompanyAlbertLabelTask" should {
    "save the new label" in {
      val companies    = genCompanies(1)
      val orchestrator = mock[AlbertOrchestrator]
      orchestrator.genActivityLabelForCompany(any[Company]) returns Future.successful(Some("new"))
      val (task, database) = buildTask(companies, orchestrator)

      task.runTask() must beEqualTo(()).await
      database(companies.head.id).albertActivityLabel must beSome("new")
    }

    "stop after 5 consecutive failures and keep the existing labels" in {
      val companies    = genCompanies(8)
      val orchestrator = mock[AlbertOrchestrator]
      orchestrator.genActivityLabelForCompany(any[Company]) returns Future.failed(AlbertError("404"))
      val (task, database) = buildTask(companies, orchestrator)

      task.runTask() must beEqualTo(()).await
      there were exactly(5)(orchestrator).genActivityLabelForCompany(any[Company])
      database.values.map(_.albertActivityLabel).toSet mustEqual Set(Some("old"))
      database.values.count(_.albertUpdateDate.isDefined) mustEqual 5
    }
  }
}
