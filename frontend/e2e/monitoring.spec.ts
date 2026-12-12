import { expect, test } from '@playwright/test';
const password = process.env.E2E_PASSWORD;
if (!password) throw new Error('Use the isolated backend browser runner');

test('administrator monitoring reads real snapshots, filters empty inventory and denies normal users', async ({
  page,
}) => {
  await page.goto('/');
  const monitor = page.getByRole('region', { name: '运行监控', exact: true });
  await expect(monitor).toHaveCount(0);
  const diagnosticResponse = page.waitForResponse(
    (r) =>
      new URL(r.url()).pathname === '/api/admin/diagnostics' &&
      r.request().method() === 'GET',
  );
  const statisticsResponse = page.waitForResponse(
    (r) =>
      new URL(r.url()).pathname === '/api/admin/order-statistics' &&
      r.request().method() === 'GET',
  );
  await page.getByLabel('账号', { exact: true }).fill('demo-admin');
  await page.getByLabel('密码', { exact: true }).fill(password);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(monitor).toBeVisible();
  const diagnostic = await (await diagnosticResponse).json();
  const statistics = await (await statisticsResponse).json();
  expect(diagnostic.health.database).toBe('UP');
  await expect(monitor.getByTestId('metric-requests')).toHaveText(
    String(diagnostic.purchase.requests),
  );
  await expect(monitor.getByTestId('pool-max')).toHaveText(
    String(diagnostic.pool.max),
  );
  await expect(monitor.getByTestId('stat-confirmed')).toHaveText(
    String(statistics.totals.confirmedOrders),
  );
  await expect(monitor).toContainText('P95 暂未采集');
  await expect(monitor).toContainText('北京时间');
  await monitor.screenshot({
    path: test.info().outputPath('monitoring-desktop.png'),
  });

  await monitor.getByLabel('活动 ID', { exact: true }).fill('9007199254740991');
  const filtered = page.waitForResponse(
    (r) =>
      new URL(r.url()).pathname === '/api/admin/order-statistics' &&
      new URL(r.url()).searchParams.get('eventId') === '9007199254740991',
  );
  await monitor.getByRole('button', { name: '应用筛选', exact: true }).click();
  const empty = await (await filtered).json();
  expect(empty.items).toEqual([]);
  expect(empty.totalElements).toBe(0);
  await expect(monitor).toContainText('暂无匹配票种');
  await expect(monitor.getByTestId('stat-confirmed')).toHaveText('0');
  await expect(
    monitor.getByRole('button', { name: '统计下一页', exact: true }),
  ).toBeDisabled();
  await monitor.getByRole('button', { name: '清空筛选', exact: true }).click();
  await expect(monitor).toContainText('当前筛选：全部活动');
  const refreshed = page.waitForResponse(
    (r) =>
      new URL(r.url()).pathname === '/api/admin/diagnostics' &&
      r.request().method() === 'GET',
  );
  await monitor.getByRole('button', { name: '刷新监控', exact: true }).click();
  const fresh = await (await refreshed).json();
  await expect(monitor.getByTestId('metric-requests')).toHaveText(
    String(fresh.purchase.requests),
  );
  expect(fresh.purchase.requests).toBe(diagnostic.purchase.requests);
  await expect(
    monitor
      .getByRole('region', { name: '购票运行指标', exact: true })
      .locator(`time[datetime="${fresh.purchase.observedAt}"]`),
  ).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= innerWidth,
    ),
  ).toBe(true);
  await monitor.screenshot({
    path: test.info().outputPath('monitoring-mobile.png'),
  });

  await page.getByRole('button', { name: '退出登录', exact: true }).click();
  await expect(monitor).toHaveCount(0);
  await page.getByLabel('账号', { exact: true }).fill('demo-user-1');
  await page.getByLabel('密码', { exact: true }).fill(password);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(
    page.getByRole('button', { name: '退出登录', exact: true }),
  ).toBeVisible();
  await expect(monitor).toHaveCount(0);
  expect((await page.request.get('/api/admin/diagnostics')).status()).toBe(403);
  expect((await page.request.get('/api/admin/order-statistics')).status()).toBe(
    403,
  );
});
