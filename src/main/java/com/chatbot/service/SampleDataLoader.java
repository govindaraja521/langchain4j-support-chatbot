package com.chatbot.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Loads sample help-center articles at startup so the chatbot has
 * something to answer from without manual ingestion.
 *
 * Remove or replace with your real article loader in production.
 */
@Component
public class SampleDataLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SampleDataLoader.class);

    private final DocumentIngestionService ingestionService;

    public SampleDataLoader(DocumentIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @Override
    public void run(ApplicationArguments args) {
        log.info("Loading sample help-center articles...");

        ingestionService.ingest(
                "How to Reset Your Password",
                "https://help.example.com/reset-password",
                """
                To reset your password:
                1. Go to the login page and click 'Forgot Password'.
                2. Enter your registered email address.
                3. Check your inbox for a reset link (valid for 15 minutes).
                4. Click the link and enter your new password.
                5. Your new password must be at least 8 characters with one uppercase letter and one number.
                If you don't receive the email within 5 minutes, check your spam folder or contact support.
                """
        );

        ingestionService.ingest(
                "How to Cancel Your Subscription",
                "https://help.example.com/cancel-subscription",
                """
                To cancel your subscription:
                1. Log in to your account and go to Account > Billing.
                2. Click 'Manage Subscription' and then 'Cancel Plan'.
                3. Select a reason for cancelling (optional) and confirm.
                4. Your access continues until the end of the current billing period.
                5. You will not be charged again after cancellation.
                For refund requests, contact billing@example.com within 7 days.
                """
        );

        ingestionService.ingest(
                "How to Update Your Billing Details",
                "https://help.example.com/billing-update",
                """
                To update your credit card or billing address:
                1. Go to Account > Billing > Payment Methods.
                2. Click 'Edit' next to the payment method you want to update.
                3. Enter the new card details and click 'Save'.
                4. Changes apply to your next billing cycle.
                We accept Visa, Mastercard, and American Express.
                We do not store full card numbers on our servers.
                """
        );

        ingestionService.ingest(
                "Contacting Customer Support",
                "https://help.example.com/contact-support",
                """
                You can reach our support team through:
                - Live chat: available on the website Mon–Fri 9am–6pm EST.
                - Email: support@example.com (response within 24 hours).
                - Phone: 1-800-123-4567 (Mon–Fri 9am–5pm EST).
                For urgent issues, use live chat or phone.
                For billing questions, email billing@example.com.
                """
        );

        log.info("Sample articles loaded successfully.");
    }
}
