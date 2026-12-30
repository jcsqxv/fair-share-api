<#import "template.ftl" as layout>
<@layout.emailLayout>
<@layout.action title=msg("fairshareLinkTitle", identityProviderDisplayName) text=msg("fairshareLinkText", linkExpirationFormatter(linkExpiration), identityProviderDisplayName) button=msg("fairshareLinkButton", identityProviderDisplayName) link=link />
</@layout.emailLayout>
