# WhatsApp booking demo with Postman

This verifies the Meta test sender, Valor webhook, invitation route, and final admin enquiry. The customer must send the chat replies from a registered test WhatsApp phone. A successful Meta message response alone does not prove that Valor received the reply or created an enquiry.

## Prepare the test

1. Use an isolated test database with Flyway `V85__whatsapp_service_booking.sql` applied and a test admin account. Keep the development and production databases untouched.
2. In the Meta developer dashboard, obtain the test business **Phone Number ID**, Graph API version, temporary test access token, and app secret. Register the recipient phone as a Meta test recipient. The business sender number and recipient number are different values.
3. Create or select an approved no-variable booking invitation template. Its text should ask the recipient to reply `BOOK`. Confirm the recipient has opted in before sending an invitation.
4. Make the backend webhook available at `https://<public-test-host>/api/v1/webhooks/whatsapp`. Configure Meta's WhatsApp `messages` webhook subscription with that callback and a strong verification token. A localhost URL cannot receive Meta's live webhook.
5. Set backend test-environment variables: `WHATSAPP_PROVIDER=meta`, `WHATSAPP_ENABLED=true`, `WHATSAPP_API_KEY`, `WHATSAPP_PHONE_NUMBER_ID`, `WHATSAPP_GRAPH_API_VERSION`, `WHATSAPP_WEBHOOK_VERIFY_TOKEN`, `WHATSAPP_APP_SECRET`, `WHATSAPP_BOOKING_TEMPLATE_NAME`, and `WHATSAPP_BOOKING_TEMPLATE_LANGUAGE`. The API key is the Meta access token. Keep these in a local secret store or untracked environment file. For the local Docker stack, put them in the untracked `deploy/.env` read by Compose; editing `Valor-Backend/.env` alone does not configure that container. Restart the backend after setting them.
6. Import `WhatsApp_Booking_Demo.postman_collection.json` and `WhatsApp_Booking_Demo.postman_environment.json` into Postman. In the environment's local values, set `baseUrl`, `metaGraphVersion`, `metaPhoneNumberId`, `testRecipient`, `testIssueMarker`, `metaAccessToken`, `webhookVerifyToken`, `adminEmail`, and `adminPassword`. Set `testRecipient` to the registered recipient's E.164 number and `testIssueMarker` to a unique non-secret value for this run, such as `demo-20261221-01`. Never export a populated environment or publish the collection with credentials.

## Run requests individually

1. **01 - Meta test template delivery:** confirms that Meta accepts a test template to the registered phone. Check that the phone actually receives it.
2. **02 - Verify Valor webhook challenge:** confirms Valor echoes the challenge for the configured verify token. Repeat the check against the public HTTPS callback URL, then complete Meta's webhook verification and subscribe to `messages`.
3. **03 - Admin login:** stores the test admin access token in the local Postman environment.
4. **04 - Send opted-in booking invitation:** run only with confirmed opt-in and an approved configured booking template. Do not retry the same recipient within 24 hours. The recipient can instead initiate the conversation by messaging `BOOK` to the Meta business sender number, in which case skip this request.
5. On the recipient phone, send or reply `BOOK`, then respond with a name, building/address, service number (`1` Maintenance, `2` Repair, `3` Modernization, `4` Safety, `5` Installation, `6` Spare Parts), issue details containing the exact `testIssueMarker`, and `YES` to submit. `NO` restarts the form; `CANCEL` stops it.
6. **05 - Confirm enquiry after WhatsApp chat:** checks that a `SERVICE` enquiry from the recipient appears in the admin queue with a `[WhatsApp booking]` message and reference. Confirm that the phone receives the same reference. This is an enquiry awaiting staff follow-up, not a confirmed appointment.

## Expected failures to diagnose

- `503` on Valor's webhook or invitation route: Meta mode, token, Phone Number ID, app secret, verify token, or template configuration is incomplete.
- `403` on webhook verification: verify token differs. `403` on inbound POST: Meta signature is absent or invalid. `403` on invitation: admin login/role is invalid.
- Meta delivery error: check test recipient registration, token validity, template approval, and sender number in the Meta dashboard.
- Invitation accepted but no chat reply: verify the public HTTPS callback and the WhatsApp Business Account `messages` subscription. The final admin list will remain empty until the customer completes `YES`.

The repository's default `.env` has mock WhatsApp delivery disabled and no Meta values, so the live requests require the configuration above. Automated backend tests use mocked Meta responses and do not send a real WhatsApp message.
