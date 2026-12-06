package com.wahoo.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** One-time device-code flow to obtain the refresh token used by the server. */
public final class OutlookOAuthSetup
{
	private static final String DEVICE_CODE_ENDPOINT =
			"https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode";
	private static final String TOKEN_ENDPOINT =
			"https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
	private static final String SCOPES = "offline_access https://outlook.office.com/SMTP.Send";

	private OutlookOAuthSetup()
	{
	}

	public static void main(String[] inArgs) throws Exception
	{
		if (inArgs.length != 1)
		{
			System.err.println("Usage: OutlookOAuthSetup <Microsoft app client ID>");
			System.exit(2);
		}

		String wkClientId = inArgs[0];
		String wkDeviceResponse = postForm(DEVICE_CODE_ENDPOINT,
				"client_id=" + encode(wkClientId) + "&scope=" + encode(SCOPES));
		String wkDeviceCode = OutlookOAuthTokenProvider.jsonString(wkDeviceResponse, "device_code");
		String wkMessage = OutlookOAuthTokenProvider.jsonString(wkDeviceResponse, "message");
		String wkInterval = OutlookOAuthTokenProvider.jsonString(wkDeviceResponse, "interval");
		String wkExpiresIn = OutlookOAuthTokenProvider.jsonString(wkDeviceResponse, "expires_in");
		if (wkDeviceCode == null || wkInterval == null || wkExpiresIn == null)
		{
			throw new IOException("Microsoft did not return a device authorization code.");
		}

		System.out.println(wkMessage == null ? "Complete Microsoft device authorization in your browser." : wkMessage);
		long wkDeadline = System.currentTimeMillis() + Long.parseLong(wkExpiresIn) * 1000L;
		long wkPollInterval = Long.parseLong(wkInterval) * 1000L;
		while (System.currentTimeMillis() < wkDeadline)
		{
			Thread.sleep(wkPollInterval);
			String wkForm = "client_id=" + encode(wkClientId)
					+ "&grant_type=" + encode("urn:ietf:params:oauth:grant-type:device_code")
					+ "&device_code=" + encode(wkDeviceCode);
			HttpResponse wkResponse = postFormWithStatus(TOKEN_ENDPOINT, wkForm);
			if (wkResponse.status >= 200 && wkResponse.status < 300)
			{
				String wkRefreshToken = OutlookOAuthTokenProvider.jsonString(wkResponse.body, "refresh_token");
				if (wkRefreshToken == null)
				{
					throw new IOException("Microsoft authorization succeeded but no refresh token was returned.");
				}
				System.out.println("Add this line to the server .env file and keep the token private:");
				System.out.println("mail.smtp.oauth.refresh.token=" + wkRefreshToken);
				return;
			}

			String wkError = OutlookOAuthTokenProvider.jsonString(wkResponse.body, "error");
			if ("authorization_pending".equals(wkError))
			{
				continue;
			}
			if ("slow_down".equals(wkError))
			{
				wkPollInterval += 5000L;
				continue;
			}
			String wkDescription = OutlookOAuthTokenProvider.jsonString(wkResponse.body, "error_description");
			throw new IOException("Microsoft device authorization failed"
					+ (wkDescription == null ? " (HTTP " + wkResponse.status + ")." : ": " + wkDescription));
		}
		throw new IOException("Microsoft device authorization code expired before consent was completed.");
	}

	private static String postForm(String inUrl, String inForm) throws IOException
	{
		HttpResponse wkResponse = postFormWithStatus(inUrl, inForm);
		if (wkResponse.status < 200 || wkResponse.status >= 300)
		{
			String wkDescription = OutlookOAuthTokenProvider.jsonString(wkResponse.body, "error_description");
			throw new IOException("Microsoft device authorization failed"
					+ (wkDescription == null ? " (HTTP " + wkResponse.status + ")." : ": " + wkDescription));
		}
		return wkResponse.body;
	}

	private static HttpResponse postFormWithStatus(String inUrl, String inForm) throws IOException
	{
		HttpURLConnection wkConnection = (HttpURLConnection) new URL(inUrl).openConnection();
		wkConnection.setRequestMethod("POST");
		wkConnection.setConnectTimeout(15000);
		wkConnection.setReadTimeout(15000);
		wkConnection.setDoOutput(true);
		wkConnection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
		byte[] wkRequest = inForm.getBytes("UTF-8");
		wkConnection.setFixedLengthStreamingMode(wkRequest.length);
		try (OutputStream wkOutput = wkConnection.getOutputStream())
		{
			wkOutput.write(wkRequest);
		}
		int wkStatus = wkConnection.getResponseCode();
		InputStream wkStream = wkStatus >= 200 && wkStatus < 300
				? wkConnection.getInputStream() : wkConnection.getErrorStream();
		String wkBody = readResponse(wkStream);
		wkConnection.disconnect();
		return new HttpResponse(wkStatus, wkBody);
	}

	private static String readResponse(InputStream inStream) throws IOException
	{
		if (inStream == null)
		{
			return "";
		}
		try (InputStream wkInput = inStream; ByteArrayOutputStream wkOutput = new ByteArrayOutputStream())
		{
			byte[] wkBuffer = new byte[4096];
			int wkLength;
			while ((wkLength = wkInput.read(wkBuffer)) != -1)
			{
				wkOutput.write(wkBuffer, 0, wkLength);
			}
			return new String(wkOutput.toByteArray(), "UTF-8");
		}
	}

	private static String encode(String inValue) throws IOException
	{
		return URLEncoder.encode(inValue, "UTF-8");
	}

	private static final class HttpResponse
	{
		private final int status;
		private final String body;

		private HttpResponse(int inStatus, String inBody)
		{
			status = inStatus;
			body = inBody;
		}
	}
}
