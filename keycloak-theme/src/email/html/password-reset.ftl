<#import "template.ftl" as layout>
<@layout.emailLayout>
<@layout.action title=msg("fairshareResetTitle") text=msg("fairshareResetText", linkExpirationFormatter(linkExpiration)) button=msg("fairshareResetButton") link=link />
</@layout.emailLayout>
