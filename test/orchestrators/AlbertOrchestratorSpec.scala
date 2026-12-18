package orchestrators

import config.AlbertConfiguration
import models.report.DetailInputValue
import org.specs2.concurrent.ExecutionEnv
import org.specs2.matcher.FutureMatchers
import org.specs2.mock.Mockito
import org.specs2.mutable
import repositories.report.ReportRepositoryInterface
import services.AlbertService
import utils.Fixtures

import java.util.UUID

class AlbertOrchestratorSpec(implicit ee: ExecutionEnv) extends mutable.Specification with Mockito with FutureMatchers {

  "AlbertOrchestrator" should {
    "not query the reports when Albert is disabled" in {
      val reportRepository = mock[ReportRepositoryInterface]
      val albertService    = new AlbertService(AlbertConfiguration(enabled = false, apiKey = ""))
      val orchestrator     = new AlbertOrchestrator(reportRepository, albertService)

      orchestrator.genProblemsForCompany(UUID.randomUUID()) must beNone.await
      there was no(reportRepository).getLatestReportsOfCompany(any[UUID], anyInt)
    }
  }

  "AlbertService" should {
    "return no result when Albert is disabled" in {
      val albertService = new AlbertService(AlbertConfiguration(enabled = false, apiKey = ""))
      val report = Fixtures
        .genReportForCompany(Fixtures.genCompany.sample.get)
        .sample
        .get
        .copy(details = List(DetailInputValue("Description :", "description")))

      albertService.classifyReport(report) must beNone.await
      albertService.qualifyReportBasedOnCodeConso(report) must beNone.await
      albertService.labelCompanyActivity(UUID.randomUUID(), Seq("description")) must beNone.await
      albertService.findProblems(Seq("description")) must beNone.await
    }
  }
}
