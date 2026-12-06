package com.wahoo.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** Retrieves and caches Outlook.com SMTP access tokens using a refresh token. */
final class OutlookOAuthTokenProvider
{
	private static final String TOKEN_ENDPOINT =
			"https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
	private static final String SMTP_SCOPE = "https://outlook.office.com/SMTP.Send";
	private static String cachedClientId;
	private static String configuredRefreshToken;
	private static String latestRefreshToken;
	private static String cachedAccessToken;
	private static long accessTokenExpiresAt;

	private OutlookOAuthTokenProvider()
	{
	}

	static synchronized String getAccessToken(String inClientId, String inRefreshToken,
			String inClientSecret) throws IOException
	{
		long wkNow = System.currentTimeMillis();
		if (inClientId.equals(cachedClientId)
				&& inRefreshToken.equals(configuredRefreshToken)
				&& cachedAccessToken != null
				&& wkNow < accessTokenExpiresAt - 60000L)
		{
			return cachedAccessToken;
		}

		StringBuilder wkForm = new StringBuilder();
		appendFormValue(wkForm, "client_id", inClientId);
		appendFormValue(wkForm, "grant_type", "refresh_token");
		String wkRefreshToken = inClientId.equals(cachedClientId)
				&& inRefreshToken.equals(configuredRefreshToken)
				&& latestRefreshToken != null ? latestRefreshToken : inRefreshToken;
		appendFormValue(wkForm, "refresh_token", wkRefreshToken);
		appendFormValue(wkForm, "scope", SMTP_SCOPE);
		if (inClientSecret != null && inClientSecret.trim().length() > 0)
		{
			appendFormValue(wkForm, "client_secret", inClientSecret.trim());
		}

		HttpURLConnection wkConnection = (HttpURLConnection) new URL(TOKEN_ENDPOINT).openConnection();
		wkConnection.setRequestMethod("POST");
		wkConnection.setConnectTimeout(15000);
		wkConnection.setReadTimeout(15000);
		wkConnection.setDoOutput(true);
		wkConnection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");

		byte[] wkRequest = wkForm.toString().getBytes("UTF-8");
		wkConnection.setFixedLengthStreamingMode(wkRequest.length);
		try (OutputStream wkOutput = wkConnection.getOutputStream())
		{
			wkOutput.write(wkRequest);
		}

		int wkStatus = wkConnection.getResponseCode();
		InputStream wkResponseStream = wkStatus >= 200 && wkStatus < 300
				? wkConnection.getInputStream() : wkConnection.getErrorStream();
		String wkResponse = readResponse(wkResponseStream);
		wkConnection.disconnect();

		if (wkStatus < 200 || wkStatus >= 300)
		{
			String wkError = jsonString(wkResponse, "error_description");
			throw new IOException("Microsoft OAuth token request failed (HTTP " + wkStatus + ")"
					+ (wkError == null ? "." : ": " + wkError));
		}

		String wkAccessToken = jsonString(wkResponse, "access_token");
		String wkExpiresIn = jsonString(wkResponse, "expires_in");
		if (wkAccessToken == null || wkExpiresIn == null)
		{
			throw new IOException("Microsoft OAuth response did not include an access token and expiry.");
		}

		cachedClientId = inClientId;
		configuredRefreshToken = inRefreshToken;
		String wkUpdatedRefreshToken = jsonString(wkResponse, "refresh_token");
		latestRefreshToken = wkUpdatedRefreshToken == null ? wkRefreshToken : wkUpdatedRefreshToken;
		cachedAccessToken = wkAccessToken;
		accessTokenExpiresAt = System.currentTimeMillis() + (Long.parseLong(wkExpiresIn) * 1000L);
		return cachedAccessToken;
	}

	private static void appendFormValue(StringBuilder inForm, String inName, String inValue)
			throws IOException
	{
		if (inForm.length() > 0)
		{
			inForm.append('&');
		}
		inForm.append(URLEncoder.encode(inName, "UTF-8"));
		inForm.append('=');
		inForm.append(URLEncoder.encode(inValue, "UTF-8"));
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

	static String jsonString(String inJson, String inName)
	{
		if (inJson == null || inName == null)
		{
			return null;
		}

		int wkIndex = skipWhitespace(inJson, 0);
		if (wkIndex >= inJson.length() || inJson.charAt(wkIndex) != '{')
		{
			return null;
		}
		wkIndex++;

		while (wkIndex < inJson.length())
		{
			wkIndex = skipWhitespace(inJson, wkIndex);
			if (wkIndex >= inJson.length() || inJson.charAt(wkIndex) == '}')
			{
				return null;
			}

			JsonString wkName = parseJsonString(inJson, wkIndex);
			if (wkName == null)
			{
				return null;
			}
			wkIndex = skipWhitespace(inJson, wkName.endIndex);
			if (wkIndex >= inJson.length() || inJson.charAt(wkIndex) != ':')
			{
				return null;
			}

			wkIndex = skipWhitespace(inJson, wkIndex + 1);
			JsonValue wkValue = parseJsonValue(inJson, wkIndex);
			if (wkValue == null)
			{
				return null;
			}
			if (inName.equals(wkName.value))
			{
				return wkValue.value;
			}

			wkIndex = skipWhitespace(inJson, wkValue.endIndex);
			if (wkIndex < inJson.length() && inJson.charAt(wkIndex) == ',')
			{
				wkIndex++;
			}
			else
			{
				return null;
			}
		}
		return null;
	}

	private static int skipWhitespace(String inJson, int inIndex)
	{
		while (inIndex < inJson.length() && Character.isWhitespace(inJson.charAt(inIndex)))
		{
			inIndex++;
		}
		return inIndex;
	}

	private static JsonString parseJsonString(String inJson, int inStart)
	{
		if (inStart >= inJson.length() || inJson.charAt(inStart) != '"')
		{
			return null;
		}

		StringBuilder wkValue = new StringBuilder();
		for (int wkIndex = inStart + 1; wkIndex < inJson.length(); wkIndex++)
		{
			char wkChar = inJson.charAt(wkIndex);
			if (wkChar == '"')
			{
				return new JsonString(wkValue.toString(), wkIndex + 1);
			}
			if (wkChar != '\\')
			{
				wkValue.append(wkChar);
				continue;
			}

			if (++wkIndex >= inJson.length())
			{
				return null;
			}
			wkChar = inJson.charAt(wkIndex);
			switch (wkChar)
			{
				case '"':
				case '\\':
				case '/':
					wkValue.append(wkChar);
					break;
				case 'b':
					wkValue.append('\b');
					break;
				case 'f':
					wkValue.append('\f');
					break;
				case 'n':
					wkValue.append('\n');
					break;
				case 'r':
					wkValue.append('\r');
					break;
				case 't':
					wkValue.append('\t');
					break;
				case 'u':
					if (wkIndex + 4 >= inJson.length())
					{
						return null;
					}
					try
					{
						wkValue.append((char) Integer.parseInt(inJson.substring(wkIndex + 1, wkIndex + 5), 16));
					}
					catch (NumberFormatException wkException)
					{
						return null;
					}
					wkIndex += 4;
					break;
				default:
					return null;
			}
		}
		return null;
	}

	private static JsonValue parseJsonValue(String inJson, int inStart)
	{
		if (inStart >= inJson.length())
		{
			return null;
		}
		if (inJson.charAt(inStart) == '"')
		{
			JsonString wkString = parseJsonString(inJson, inStart);
			return wkString == null ? null : new JsonValue(wkString.value, wkString.endIndex);
		}

		int wkIndex = inStart;
		int wkDepth = 0;
		boolean wkInString = false;
		boolean wkEscaped = false;
		while (wkIndex < inJson.length())
		{
			char wkChar = inJson.charAt(wkIndex);
			if (wkInString)
			{
				if (wkEscaped)
				{
					wkEscaped = false;
				}
				else if (wkChar == '\\')
				{
					wkEscaped = true;
				}
				else if (wkChar == '"')
				{
					wkInString = false;
				}
			}
			else if (wkChar == '"')
			{
				wkInString = true;
			}
			else if (wkChar == '{' || wkChar == '[')
			{
				wkDepth++;
			}
			else if (wkChar == '}' || wkChar == ']')
			{
				if (wkDepth == 0)
				{
					break;
				}
				wkDepth--;
			}
			else if (wkChar == ',' && wkDepth == 0)
			{
				break;
			}
			wkIndex++;
		}

		String wkValue = inJson.substring(inStart, wkIndex).trim();
		if (wkValue.length() == 0)
		{
			return null;
		}
		for (int wkDigitIndex = 0; wkDigitIndex < wkValue.length(); wkDigitIndex++)
		{
			if (wkValue.charAt(wkDigitIndex) < '0' || wkValue.charAt(wkDigitIndex) > '9')
			{
				return new JsonValue(null, wkIndex);
			}
		}
		return new JsonValue(wkValue, wkIndex);
	}

	private static final class JsonString
	{
		private final String value;
		private final int endIndex;

		private JsonString(String inValue, int inEndIndex)
		{
			value = inValue;
			endIndex = inEndIndex;
		}
	}

	private static final class JsonValue
	{
		private final String value;
		private final int endIndex;

		private JsonValue(String inValue, int inEndIndex)
		{
			value = inValue;
			endIndex = inEndIndex;
		}
	}
}
