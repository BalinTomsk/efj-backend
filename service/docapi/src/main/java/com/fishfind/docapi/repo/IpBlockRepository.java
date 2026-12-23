package com.fishfind.docapi.repo;

/**
 * The website's per-request IP ban check (1.59.0), so a page that reads only docapi
 * ({@code Editor/WindshieldListCA.aspx}) needs no SQL Server connection for it: {@code dbo.IsIpBlocked(@ip4)} (banned
 * or a cloud-provider address) or {@code dbo.IsIpBanned(@ip4)} (banned only), as the website's
 * {@code Global.asax.cs IsRequestIpBlocked} chooses with its {@code BlockCloudProviderIps} setting.
 */
public interface IpBlockRepository {

    /**
     * @param ip    a normalized IPv4 or IPv6 address (validated by {@code IpBlockController})
     * @param cloud true: {@code dbo.IsIpBlocked}; false: {@code dbo.IsIpBanned}
     */
    boolean blocked(String ip, boolean cloud);
}
