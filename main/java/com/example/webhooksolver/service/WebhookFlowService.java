package com.example.webhooksolver.service;

import com.example.webhooksolver.model.GenerateWebhookRequest;
import com.example.webhooksolver.model.GenerateWebhookResponse;
import com.example.webhooksolver.model.SubmitRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
public class WebhookFlowService implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(WebhookFlowService.class);

    private final RestTemplate restTemplate;

    @Value("${hiring.generate.url}")
    private String generateUrl;

    @Value("${hiring.test.url}")
    private String testUrlFallback; // fallback in case response doesn't provide full URL

    @Value("${app.name}")
    private String name;

    @Value("${app.regNo}")
    private String regNo;

    @Value("${app.email}")
    private String email;

    public WebhookFlowService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            log.info("Starting webhook flow on application startup for regNo={}", regNo);

            // 1. Generate webhook
            GenerateWebhookRequest genReq = new GenerateWebhookRequest(name, regNo, email);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<GenerateWebhookRequest> requestEntity = new HttpEntity<>(genReq, headers);

            ResponseEntity<GenerateWebhookResponse> resp = restTemplate.exchange(
                    generateUrl,
                    HttpMethod.POST,
                    requestEntity,
                    GenerateWebhookResponse.class
            );

            if (!resp.getStatusCode().is2xxSuccessful() || resp.getBody() == null) {
                log.error("Failed to generate webhook. Status: {}, body: {}", resp.getStatusCode(), resp.getBody());
                return;
            }

            GenerateWebhookResponse body = resp.getBody();
            String webhookUrl = body.getWebhook();
            String accessToken = body.getAccessToken();

            log.info("Received webhookUrl={} accessTokenPresent={}", webhookUrl, (accessToken != null));

            if (webhookUrl == null || webhookUrl.isEmpty()) {
                log.warn("No webhook URL returned; using fallback test URL from properties.");
                webhookUrl = testUrlFallback;
            }

            // 2. Always resolve SQL using odd solution (since even removed)
            String finalSql = sqlForOdd();

            // 3. Log the SQL solution
            log.info("Resolved final SQL: {}", finalSql);

            // 4. Submit final SQL query to webhook URL using JWT in Authorization header
            HttpHeaders submitHeaders = new HttpHeaders();
            submitHeaders.setContentType(MediaType.APPLICATION_JSON);
            if (accessToken != null && !accessToken.isBlank()) {
                String bearer = accessToken.startsWith("Bearer ") ? accessToken : "Bearer " + accessToken;
                submitHeaders.set("Authorization", bearer);
            } else {
                log.warn("No accessToken provided; submission will be attempted without Authorization header.");
            }

            SubmitRequest submitBody = new SubmitRequest(finalSql);
            HttpEntity<SubmitRequest> submitEntity = new HttpEntity<>(submitBody, submitHeaders);

            ResponseEntity<String> submitResp = restTemplate.postForEntity(webhookUrl, submitEntity, String.class);
            log.info("Submission response code: {}, body: {}", submitResp.getStatusCode(), submitResp.getBody());

        } catch (Exception ex) {
            log.error("Exception while running webhook flow", ex);
        }
    }

    private String sqlForOdd() {
        return """
        SELECT 
            t.salary AS SALARY,
            CONCAT(e.first_name, ' ', e.last_name) AS NAME,
            e.age AS AGE,
            d.department_name AS DEPARTMENT_NAME
        FROM transactions t
        JOIN employees e ON t.emp_id = e.id
        JOIN departments d ON e.department_id = d.id
        WHERE EXTRACT(DAY FROM t.transaction_date) <> 1
          AND t.salary = (
              SELECT MAX(salary)
              FROM transactions
              WHERE EXTRACT(DAY FROM transaction_date) <> 1
          );
        """;
    }
}
