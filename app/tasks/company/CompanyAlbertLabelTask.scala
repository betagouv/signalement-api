package tasks.company

import config.TaskConfiguration
import models.company.Company
import orchestrators.AlbertOrchestrator
import org.apache.pekko.actor.ActorSystem
import repositories.company.CompanyRepositoryInterface
import repositories.tasklock.TaskRepositoryInterface
import tasks.ScheduledTask
import tasks.model.TaskSettings.FrequentTaskSettings
import utils.Logs.RichLogger

import java.time.OffsetDateTime
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.duration._
import scala.util.Success

class CompanyAlbertLabelTask(
    actorSystem: ActorSystem,
    taskConfiguration: TaskConfiguration,
    companyRepository: CompanyRepositoryInterface,
    albertOrchestrator: AlbertOrchestrator,
    taskRepository: TaskRepositoryInterface
)(implicit
    executionContext: ExecutionContext
) extends ScheduledTask(13, "company_albert_label_task", taskRepository, actorSystem, taskConfiguration) {

  override val taskSettings = FrequentTaskSettings(interval = 1.hour)

  private val COMPANIES_PROCESSED_EACH_RUN = 1000
  private val MAX_CONSECUTIVE_FAILURES     = 5

  override def runTask(): Future[Unit] = {
    val outdatedCutoffDate = OffsetDateTime.now().minusMonths(2)
    for {
      companies <- companyRepository.findWithOutdatedAlbertActivityLabel(
        outdatedCutoffDate,
        limit = COMPANIES_PROCESSED_EACH_RUN
      )
      _ <- processCompanies(companies, consecutiveFailures = 0)
    } yield ()
  }

  // Stops the run when Albert looks unavailable, to avoid useless calls and SQL queries
  private def processCompanies(companies: List[Company], consecutiveFailures: Int): Future[Unit] =
    companies match {
      case Nil => Future.unit
      case _ if consecutiveFailures >= MAX_CONSECUTIVE_FAILURES =>
        logger.warnWithTitle(
          "albert_label_task_stopped",
          s"Albert failed $consecutiveFailures times in a row, stopping until next run"
        )
        Future.unit
      case company :: others =>
        processCompany(company).flatMap { isSuccess =>
          processCompanies(others, if (isSuccess) 0 else consecutiveFailures + 1)
        }
    }

  // Returns false if the call to Albert failed
  private def processCompany(company: Company): Future[Boolean] = {
    logger.infoWithTitle(s"albert_label_company", s"Will try to label company ${company.siret}")
    for {
      result <- albertOrchestrator.genActivityLabelForCompany(company).transform(Success(_))
      _ = result.failed.foreach(err => logger.error(s"Didn't get a result from Albert for ${company.siret}", err))
      _ <- companyRepository.update(
        company.id,
        company.copy(
          // Without a new label, we keep the previous one
          albertActivityLabel = result.toOption.flatten.orElse(company.albertActivityLabel),
          // Process may fail for various reasons (ex: bad result from Albert, or no reports with description)
          // We still always update the date : we won't try to process this one again until it's expired
          albertUpdateDate = Some(OffsetDateTime.now())
        )
      )
    } yield result.isSuccess
  }

}
