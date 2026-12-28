<#-- One layout for every email Keycloak sends, the same as the API's emails. Email programs
     need tables and inline styles. The style block only adds what can't be inline. -->
<#macro emailLayout>
<!DOCTYPE html>
<html lang="${locale.language}" dir="${(ltr)?then('ltr','rtl')}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="light dark">
<meta name="supported-color-schemes" content="light dark">
<style>
  :root { color-scheme: light dark; supported-color-schemes: light dark; }
  a { color: #17171c; word-break: break-word; }
  p { margin: 0 0 16px; }
  @media (prefers-color-scheme: dark) {
    .page { background: #101013 !important; }
    .text, .text a { color: #f4f4f6 !important; }
    .button { background: #f4f4f6 !important; }
    .button a { color: #101013 !important; }
    .footer, .footer a { color: #ababb6 !important; }
    .footer { border-color: #34343c !important; }
  }
</style>
</head>
<body class="page" style="margin:0;padding:0;background:#ffffff">
<table class="page" role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" bgcolor="#ffffff" style="background:#ffffff">
<tr><td align="center" style="padding:24px 16px">
<!--[if mso]><table role="presentation" width="560" cellpadding="0" cellspacing="0" border="0"><tr><td><![endif]-->
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="max-width:560px">
<tr><td class="text" align="left" style="padding:0 0 32px;font-family:Arial,Helvetica,sans-serif;font-size:20px;line-height:24px;font-weight:bold;color:#17171c">FairShare</td></tr>
<tr><td class="text" align="left" style="font-family:Arial,Helvetica,sans-serif;font-size:16px;line-height:24px;color:#17171c;word-break:break-word">
<#nested>
</td></tr>
<tr><td class="footer" align="left" style="padding:16px 0 0;border-top:1px solid #dadae0;font-family:Arial,Helvetica,sans-serif;font-size:13px;line-height:20px;color:#5c5c66">${msg("fairshareFooter")}</td></tr>
</table>
<!--[if mso]></td></tr></table><![endif]-->
</td></tr>
</table>
</body>
</html>
</#macro>

<#-- A title, what to know, one button, and the link written out. -->
<#macro action title text button link>
<h1 style="margin:0 0 16px;font-size:28px;line-height:34px;font-weight:bold">${title}</h1>
<p style="margin:0 0 24px">${text}</p>
<table role="presentation" cellpadding="0" cellspacing="0" border="0" style="margin:0 0 24px">
<tr><td class="button" align="center" bgcolor="#17171c" style="background:#17171c;mso-padding-alt:14px 24px"><a href="${link}" style="display:inline-block;padding:14px 24px;font-weight:bold;line-height:20px;color:#ffffff;text-decoration:none">${button}</a></td></tr>
</table>
<p style="margin:0 0 32px;font-size:13px;line-height:20px;word-break:break-all;overflow-wrap:anywhere"><a href="${link}" style="color:#17171c">${link}</a></p>
</#macro>
