<#import "template.ftl" as layout>
<@layout.emailLayout>
<@layout.action title=msg("fairshareNewEmailTitle") text=msg("fairshareNewEmailText", linkExpirationFormatter(linkExpiration)) button=msg("fairshareNewEmailButton") link=link />
</@layout.emailLayout>
