package com.mirante.platform;

import com.mirante.api.ApiException;
import com.mirante.persistence.ArtifactStorage;
import com.mirante.persistence.entity.Project;
import com.mirante.persistence.repository.ProjectRepository;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Projetos do usuário: lista/criação com limite de 5 e exclusão com cascata + limpeza de volume. */
@Service
public class ProjectService {

  public static final int MAX_PROJECTS_PER_USER = 5;
  public static final int MAX_NAME_LENGTH = 80;

  private static final Logger log = LoggerFactory.getLogger(ProjectService.class);

  private final ProjectRepository projects;
  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;
  private final ArtifactStorage storage;

  public ProjectService(
      ProjectRepository projects,
      JdbcClient jdbc,
      PlatformTransactionManager transactionManager,
      ArtifactStorage storage) {
    this.projects = projects;
    this.jdbc = jdbc;
    this.transactions = new TransactionTemplate(transactionManager);
    this.storage = storage;
  }

  public PlatformDtos.ProjectList list(UUID ownerId) {
    List<PlatformDtos.ProjectView> items =
        projects.findByOwnerIdOrderByCreatedAtAscIdAsc(ownerId).stream()
            .map(ProjectService::view)
            .toList();
    return new PlatformDtos.ProjectList(items);
  }

  public PlatformDtos.ProjectDetail detail(UUID ownerId, UUID projectId) {
    List<PlatformDtos.ProjectView> projects =
        jdbc.sql(
                """
                SELECT id, name, created_at
                FROM project
                WHERE id = :projectId AND owner_id = :ownerId
                """)
            .param("projectId", projectId)
            .param("ownerId", ownerId)
            .query(
                (rs, rowNum) ->
                    new PlatformDtos.ProjectView(
                        rs.getObject("id", UUID.class),
                        rs.getString("name"),
                        rs.getTimestamp("created_at").toInstant()))
            .list();
    if (projects.isEmpty()) throw projectNotFound();
    List<PlatformDtos.ProjectRunView> runs =
        jdbc.sql(
                """
                SELECT r.id AS run_id, r.snapshot_id, s.source_type, s.source_ref,
                  s.status AS snapshot_status, r.status, r.stage, r.progress,
                  r.error_code, r.error_message, r.created_at, r.started_at,
                  r.finished_at, r.updated_at
                FROM analysis_run r
                JOIN snapshot s ON s.id = r.snapshot_id
                WHERE s.project_id = :projectId
                ORDER BY r.created_at DESC, r.id DESC
                """)
            .param("projectId", projectId)
            .query(
                (rs, rowNum) ->
                    new PlatformDtos.ProjectRunView(
                        rs.getObject("run_id", UUID.class),
                        rs.getObject("snapshot_id", UUID.class),
                        rs.getString("source_type"),
                        rs.getString("source_ref"),
                        rs.getString("snapshot_status"),
                        rs.getString("status"),
                        rs.getString("stage"),
                        rs.getInt("progress"),
                        rs.getString("error_code") == null
                            ? null
                            : new PlatformDtos.RunErrorView(
                                rs.getString("error_code"),
                                rs.getString("error_message") == null
                                    ? ""
                                    : rs.getString("error_message")),
                        rs.getTimestamp("created_at").toInstant(),
                        instantOrNull(rs.getTimestamp("started_at")),
                        instantOrNull(rs.getTimestamp("finished_at")),
                        rs.getTimestamp("updated_at").toInstant()))
            .list();
    return new PlatformDtos.ProjectDetail(
        projects.get(0).id(), projects.get(0).name(), projects.get(0).createdAt(), runs);
  }

  private static Instant instantOrNull(Timestamp timestamp) {
    return timestamp == null ? null : timestamp.toInstant();
  }

  public PlatformDtos.ProjectView create(UUID ownerId, String rawName) {
    String name = validateName(rawName);
    return transactions.execute(
        status -> {
          lockUser(ownerId);
          if (projects.countByOwnerId(ownerId) >= MAX_PROJECTS_PER_USER) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "PROJECT_LIMIT_REACHED",
                "Limite de projetos atingido");
          }
          Project project = new Project(UUID.randomUUID(), ownerId, name, Instant.now());
          projects.save(project);
          return view(project);
        });
  }

  public void delete(UUID ownerId, UUID projectId) {
    List<UUID> snapshotIds = new ArrayList<>();
    List<UUID> runIds = new ArrayList<>();
    transactions.executeWithoutResult(
        status -> {
          List<UUID> owners =
              jdbc.sql("SELECT owner_id FROM project WHERE id = :projectId FOR UPDATE")
                  .param("projectId", projectId)
                  .query(UUID.class)
                  .list();
          if (owners.isEmpty() || !ownerId.equals(owners.get(0))) {
            throw projectNotFound();
          }
          snapshotIds.addAll(
              jdbc.sql("SELECT id FROM snapshot WHERE project_id = :projectId ORDER BY id")
                  .param("projectId", projectId)
                  .query(UUID.class)
                  .list());
          runIds.addAll(
              jdbc.sql(
                      """
                      SELECT r.id
                      FROM analysis_run r
                      JOIN snapshot s ON s.id = r.snapshot_id
                      WHERE s.project_id = :projectId
                      ORDER BY r.id
                      """)
                  .param("projectId", projectId)
                  .query(UUID.class)
                  .list());
          projects.deleteById(projectId);
        });
    try {
      storage.deleteDataDirectories(snapshotIds, runIds);
    } catch (RuntimeException e) {
      log.warn(
          "Falha ao remover diretórios do projeto no volume ({})",
          e.getClass().getSimpleName());
    }
  }

  private void lockUser(UUID ownerId) {
    List<UUID> rows =
        jdbc.sql("SELECT id FROM app_user WHERE id = :ownerId FOR UPDATE")
            .param("ownerId", ownerId)
            .query(UUID.class)
            .list();
    if (rows.isEmpty()) {
      throw new ApiException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Autenticação obrigatória");
    }
  }

  private static String validateName(String rawName) {
    if (rawName == null) throw invalidName();
    String name = rawName.trim();
    if (name.isEmpty()
        || name.length() > MAX_NAME_LENGTH
        || name.chars().anyMatch(Character::isISOControl)) {
      throw invalidName();
    }
    return name;
  }

  private static ApiException invalidName() {
    return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Nome inválido");
  }

  private static ApiException projectNotFound() {
    return new ApiException(HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Projeto não encontrado");
  }

  private static PlatformDtos.ProjectView view(Project project) {
    return new PlatformDtos.ProjectView(project.id, project.name, project.createdAt);
  }
}
