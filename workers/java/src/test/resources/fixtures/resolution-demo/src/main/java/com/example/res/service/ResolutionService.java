package com.example.res.service;

import com.example.res.client.AccountFeign;
import com.example.res.client.DynamicFeign;
import com.example.res.domain.Account;
import com.example.res.domain.Orphan;
import com.example.res.model.AccountSummary;
import com.example.res.model.Profile;
import com.example.res.model.Settings;
import com.example.res.repository.AccountRepository;
import com.example.res.repository.OrphanRepository;
import com.external.ExternalClient;
import com.external.ExternalPayload;
import com.external.OtherExternal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.reactive.function.client.WebClient;

@Service
public class ResolutionService {
  private final Logger log = LoggerFactory.getLogger(ResolutionService.class);
  private final AccountRepository accountRepository;
  private final OrphanRepository orphanRepository;
  private final AccountFeign accountFeign;
  private final DynamicFeign dynamicFeign;
  private final AsyncNotifier asyncNotifier;
  @Value("${payments.base-url}")
  private String paymentsBaseUrl;

  private final RestTemplate restTemplate = new RestTemplate();
  private final RestClient restClient = RestClient.builder().baseUrl(paymentsBaseUrl).build();
  private final WebClient webClient =
      WebClient.builder().baseUrl("https://reports.example.com/api").build();
  private final ExternalClient externalClient = new ExternalClient();

  @Value("${payments.api-key}")
  private String apiKey;

  public ResolutionService(
      AccountRepository accountRepository,
      OrphanRepository orphanRepository,
      AccountFeign accountFeign,
      DynamicFeign dynamicFeign,
      AsyncNotifier asyncNotifier) {
    this.accountRepository = accountRepository;
    this.orphanRepository = orphanRepository;
    this.accountFeign = accountFeign;
    this.dynamicFeign = dynamicFeign;
    this.asyncNotifier = asyncNotifier;
  }

  public void lombokAccess(Profile profile, Settings settings) {
    String name = profile.getDisplayName();
    boolean active = profile.isActive();
    profile.setDisplayName(name);
    String title = profile.getTitle();
    int retries = settings.getRetries();
    log.info("profile {} active={} title={} retries={}", name, active, title, retries);
  }

  @Transactional
  public AccountSummary repositoryCrud(Account account, Orphan orphan) {
    accountRepository.save(account);
    accountRepository.findById(1L);
    accountRepository.deleteById(1L);
    accountRepository.findByName("x");
    accountRepository.findActive();
    accountRepository.purgeNative(1L);
    orphanRepository.save(orphan);
    AccountSummary summary = new AccountSummary("ok");
    String message = summary.message();
    return summary;
  }

  public void fallback(ExternalPayload payload) {
    single(payload);
    helper(payload);
  }

  public void helper(ExternalPayload payload) {}

  public void helper(OtherExternal payload) {}

  public void single(ExternalPayload payload) {}

  public void unresolvedCalls() {
    log.debug("debug {}", "x");
    String text = "abc";
    text.trim();
    externalClient.call().trim();
  }

  public void externalCalls(String dynamicUrl) {
    restTemplate.getForObject(
        "https://api.partner.example/v1/items?token=super-secret-query", String.class);
    restTemplate.postForObject(
        "https://api.partner.example/v1/orders", "body", String.class);
    restTemplate.getForObject(dynamicUrl, String.class);
    restClient.get().uri("/v1/charges/1").retrieve().body(String.class);
    restClient.get().uri(dynamicUrl).retrieve().body(String.class);
    webClient.post().uri("/v2/jobs").retrieve().bodyToMono(String.class);
    accountFeign.getAccount(1L);
    dynamicFeign.getDynamic();
  }

  public void asyncCalls() {
    asyncNotifier.notifyUser("a");
    asyncNotifier.syncWork();
    asyncNotifier.futureResult();
  }

  public void localProfile() {
    Profile profile = new Profile();
    String name = profile.getDisplayName();
    profile.setDisplayName(name);
  }
}
