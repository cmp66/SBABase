# Outlook.com email authentication

This guide describes how email authentication works in SBABase and what to do
to keep it working in the deployed NABL application.

## How sending works

`Email.sendMail` and `Email.sendMailWithAttachment` load SMTP settings from a
Java properties file. The path comes from the JVM system property `sba.env`;
when that property is unset, the code looks for `.env` in the server's working
directory. Despite the default filename, the file is Java properties syntax
(`key=value`), not shell `.env` syntax: do not use `export`, shell substitutions,
or quoted values.

For each send, the code reads the configured Microsoft client ID and refresh
token. `OutlookOAuthTokenProvider` exchanges the refresh token for an access
token at Microsoft's consumer account endpoint, caches the access token in
memory until near expiry, and uses the token to authenticate to SMTP with
XOAUTH2. SMTP uses STARTTLS on port 587. There is no Microsoft password or
client secret in this flow.

The servlet sends a `Server started` email while `ControllerServlet` initializes.
Consequently, a token or SMTP configuration problem can appear in Tomcat's
startup log even though the failure is in the startup email operation.

## Microsoft app registration

Register an application in Microsoft Entra with **Personal Microsoft accounts
only** as the supported account type. This matches the `consumers` OAuth
endpoint used by the code; the tenant ID is not configured in SBABase.

In the registration:

1. Copy the **Application (client) ID**.
2. Under **Authentication → Advanced settings**, enable **Allow public client
   flows**. The setup utility uses device-code authorization.
3. Under **API permissions**, add **Microsoft Graph → Delegated permissions →
   SMTP.Send**. The setup utility requests
   `https://outlook.office.com/SMTP.Send` and `offline_access` during device
   authorization. The user grants consent while completing that flow.

Do not add the app-only `SMTP.SendAsApp` permission for this setup. That is a
different flow and requires Exchange Online service-principal and mailbox
configuration. Microsoft's documentation lists the [delegated SMTP.Send
permission](https://learn.microsoft.com/graph/permissions-reference#smtp-send),
the [SMTP OAuth scope and XOAUTH2 flow](https://learn.microsoft.com/en-us/exchange/client-developer/legacy-protocols/how-to-authenticate-an-imap-pop-smtp-application-by-using-oauth),
and [device-code public client configuration](https://learn.microsoft.com/en-us/azure/active-directory/develop/scenario-desktop-app-registration).

## Get or renew a refresh token

From the SBABase project directory, run:

```sh
java -cp target/sba.jar com.wahoo.util.OutlookOAuthSetup YOUR_CLIENT_ID
```

Follow the device authorization URL and code printed by the utility. Sign in
with the personal Microsoft account that owns the Outlook.com mailbox. The
utility prints a `mail.smtp.oauth.refresh.token=...` line after authorization.
Treat the token as a password: do not commit it, paste it into tickets, or put
it in the application jar.

## Server properties

Store the settings in a file outside the repository and web application. For
Outlook.com, Microsoft's current SMTP settings are
[`smtp-mail.outlook.com`, port `587`, STARTTLS, OAuth2](https://support.microsoft.com/en-us/outlook/pop-imap-and-smtp-settings-for-outlook-com).

```properties
mail.smtp.host=smtp-mail.outlook.com
mail.smtp.port=587
mail.smtp.user=your-account-sign-in-address
mail.smtp.from=your-outlook-alias
mail.smtp.oauth.client.id=YOUR_CLIENT_ID
mail.smtp.oauth.refresh.token=YOUR_REFRESH_TOKEN
```

`mail.smtp.user` must identify the Outlook.com account that authorized the
application. `mail.smtp.from` is optional; set it to an alias that is configured
and permitted as a send-from address on that account. If omitted, the From
address passed by the caller is used.

Configure Tomcat with a JVM option such as:

```text
-Dsba.env=/run/secrets/sba-smtp.properties
```

In the current NABL Docker Compose deployment, that path is mounted from
`/deploy/smtp/sba-smtp.properties` on the host as a read-only file. Keep the
host file readable by the Tomcat process and restrict access to it. The
`deploy-webapp.py` script syncs the `NABL/` webapp tree and restarts Tomcat; it
does not sync this secret file or Compose settings.

## Ongoing maintenance

No interactive sign-in is needed for each email. The application requests
access tokens silently with the refresh token. Keep the app registration,
client ID, delegated SMTP.Send permission, account, and server properties file
available. Do not publish or commit the refresh token.

Microsoft documents a default refresh-token lifetime of 90 days for most
application types; a token can also be revoked sooner. Microsoft returns a
replacement refresh token when one is used and recommends securely replacing
the old token with the new one ([refresh-token guidance](https://learn.microsoft.com/en-us/entra/identity-platform/refresh-tokens)).

**Current implementation limitation:** the token provider keeps a replacement
refresh token in Tomcat memory, but does not write it back to the properties
file. After a Tomcat restart, it starts again with the token in that file. To
avoid relying on the original token beyond its expected lifetime, set a
reminder for about 60 days after authorization. Run the setup utility again,
replace `mail.smtp.oauth.refresh.token` in the host file with the newly printed
token, then trigger a test email. The 60-day reminder is a maintenance buffer,
not a Microsoft-guaranteed expiration date.

If sending fails earlier, inspect Tomcat logs for a token endpoint error such
as `invalid_grant` or an SMTP XOAUTH2 authentication failure. Reauthorize with
the setup utility and update the host properties file. A password change does
not necessarily revoke a device-code refresh token, but account security
events, explicit token revocation, withdrawn consent, or deleting/disabling the
app registration can require authorization again.

## Deployment note

Deploy the small `target/sba.jar` to `NABL/WEB-INF/lib/sba.jar`. Keep the
application's other dependencies in place. Replace old, overlapping JavaMail
and activation jars with the versions built for this code (`jakarta.mail`
1.6.8 and `jakarta.activation` 1.2.2); do not deploy
`sba-jar-with-dependencies.jar` as the sole webapp library because it bundles
dependencies that Tomcat supplies separately.
