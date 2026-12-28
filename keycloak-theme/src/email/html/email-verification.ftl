<#import "template.ftl" as layout>
<@layout.emailLayout>
<@layout.action title=msg("fairshareVerifyTitle") text=msg("fairshareVerifyText", linkExpirationFormatter(linkExpiration)) button=msg("fairshareVerifyButton") link=link />
</@layout.emailLayout>
