import { expect, test, type Page } from '@playwright/test';

const password = process.env.E2E_PASSWORD;
if (!password)
  throw new Error(
    'E2E_PASSWORD must be supplied by the isolated backend runner',
  );
async function signIn(page: Page, username: string) {
  const account = page.getByRole('region', { name: '账号登录' });
  await account.getByLabel('账号', { exact: true }).fill(username);
  await account.getByLabel('密码', { exact: true }).fill(password!);
  await account.getByRole('button', { name: '登录', exact: true }).click();
  await expect(account.getByText(username, { exact: true })).toBeVisible();
}
async function signOut(page: Page) {
  await page.getByRole('button', { name: '退出登录', exact: true }).click();
  await expect(page.getByLabel('密码', { exact: true })).toBeVisible();
}
const beijing = (offset: number) =>
  new Date(Date.now() + offset + 8 * 3600000).toISOString().slice(0, 16);

test('ticketing lifecycle uses real management, purchase, own orders, cancellation and new intent', async ({
  page,
}) => {
  await page.goto('/');
  await signIn(page, 'demo-admin');
  const admin = page.getByRole('region', { name: '活动管理' });
  await expect(admin).toBeVisible();
  const name = `浏览器音乐会-${Date.now()}`;
  await admin.getByLabel('活动名称', { exact: true }).fill(name);
  await admin.getByLabel('地点', { exact: true }).fill('合成测试剧场');
  await admin
    .getByLabel('描述', { exact: true })
    .fill('浏览器完整链路合成数据');
  await admin.getByLabel('活动开始', { exact: true }).fill(beijing(7200000));
  await admin.getByLabel('售票开始', { exact: true }).fill(beijing(-3600000));
  await admin.getByLabel('售票结束', { exact: true }).fill(beijing(3600000));
  await admin.getByRole('button', { name: '创建草稿', exact: true }).click();
  await expect(admin.getByText('草稿已保存', { exact: true })).toBeVisible();
  const hidden = await (await page.request.get('/api/events')).json();
  expect(
    hidden.items.some((item: { name: string }) => item.name === name),
  ).toBe(false);
  await admin.getByLabel('票种名称', { exact: true }).fill('浏览器普通票');
  await admin.getByLabel('票价（分）', { exact: true }).fill('19900');
  await admin.getByLabel('总库存', { exact: true }).fill('3');
  await admin.getByRole('button', { name: '添加票种', exact: true }).click();
  await expect(admin.getByText('票种已保存', { exact: true })).toBeVisible();
  await admin.getByRole('button', { name: '发布活动', exact: true }).click();
  await expect(admin.getByText('活动已发布', { exact: true })).toBeVisible();
  await expect(admin.getByLabel('活动名称', { exact: true })).toBeDisabled();
  await signOut(page);
  await signIn(page, 'demo-user-1');
  const tickets = page.getByRole('region', { name: '活动与购票' });
  await tickets.getByRole('button', { name: '查看详情', exact: true }).click();
  await expect(tickets).toContainText('¥199.00');
  const keys: string[] = [];
  page.on('request', (request) => {
    if (
      request.method() === 'POST' &&
      new URL(request.url()).pathname === '/api/orders'
    )
      keys.push(request.headers()['idempotency-key'] ?? '');
  });
  await tickets
    .getByRole('button', { name: '购买浏览器普通票', exact: true })
    .click();
  await expect(tickets.getByRole('region', { name: '购票结果' })).toContainText(
    '购票成功',
  );
  await tickets.getByRole('button', { name: '我的订单', exact: true }).click();
  await expect(
    tickets.getByRole('button', { name: '取消订单', exact: true }),
  ).toBeVisible();
  const firstPage = await (await page.request.get('/api/orders')).json();
  const originalId: string = firstPage.items[0].orderId;
  await tickets.getByRole('button', { name: '查看订单', exact: true }).click();
  await expect(
    tickets.getByRole('article', { name: '订单详情' }),
  ).toContainText(originalId);
  await tickets.getByRole('button', { name: '取消订单', exact: true }).click();
  await expect(tickets).toContainText('取消成功');
  await tickets.getByRole('button', { name: '浏览活动', exact: true }).click();
  await tickets
    .getByRole('button', { name: '发起新的购票', exact: true })
    .click();
  await tickets
    .getByRole('button', { name: '购买浏览器普通票', exact: true })
    .click();
  await expect(tickets.getByRole('region', { name: '购票结果' })).toContainText(
    '购票成功',
  );
  expect(keys).toHaveLength(2);
  expect(keys[0]).toBeTruthy();
  expect(keys[0]).not.toBe(keys[1]);
  await signOut(page);
  await signIn(page, 'demo-user-2');
  await tickets.getByRole('button', { name: '我的订单', exact: true }).click();
  await expect(tickets).toContainText('暂无订单');
  expect((await page.request.get(`/api/orders/${originalId}`)).status()).toBe(
    404,
  );
  await signOut(page);
  await signIn(page, 'demo-admin');
  await admin
    .getByRole('listitem')
    .filter({ hasText: name })
    .getByRole('button', { name: '管理此活动', exact: true })
    .click();
  await admin.getByRole('button', { name: '关闭活动', exact: true }).click();
  await expect(admin.getByText('活动已关闭', { exact: true })).toBeVisible();
  await expect(admin).toContainText(
    '该活动已关闭，活动时间和票种配置不能再修改',
  );
  await expect(admin.getByLabel('活动开始', { exact: true })).toBeDisabled();
  await expect(
    admin.getByRole('button', { name: '添加票种', exact: true }),
  ).toBeDisabled();
  await admin.screenshot({
    path: test.info().outputPath('closed-activity-readonly.png'),
  });
  await admin.getByRole('button', { name: '新建活动', exact: true }).click();
  await expect(admin.getByLabel('活动开始', { exact: true })).toBeEnabled();
  await expect(
    admin.getByRole('button', { name: '创建草稿', exact: true }),
  ).toBeEnabled();
  await signOut(page);
  await signIn(page, 'demo-user-1');
  await tickets.getByRole('button', { name: '查看详情', exact: true }).click();
  await expect(
    tickets.getByRole('button', { name: '购买浏览器普通票', exact: true }),
  ).toBeDisabled();
  await tickets.getByRole('button', { name: '我的订单', exact: true }).click();
  await tickets.getByRole('button', { name: '取消订单', exact: true }).click();
  await expect(tickets).toContainText('取消成功');
  const finalPage = await (await page.request.get('/api/orders')).json();
  expect(finalPage.totalElements).toBe(2);
  expect(
    finalPage.items.every(
      (item: { status: string }) => item.status === 'CANCELLED',
    ),
  ).toBe(true);
  const publicPage = await (await page.request.get('/api/events')).json();
  expect(publicPage.items[0].ticketTypes[0].availableStock).toBe(3);
  await page.screenshot({
    path: test.info().outputPath('ticketing-complete.png'),
    fullPage: true,
  });
  await signOut(page);
  await signIn(page, 'demo-admin');
  const monitor = page.getByRole('region', { name: '运行监控', exact: true });
  await monitor
    .getByLabel('活动 ID', { exact: true })
    .fill(String(publicPage.items[0].id));
  const snapshot = page.waitForResponse(
    (r) =>
      new URL(r.url()).pathname === '/api/admin/order-statistics' &&
      new URL(r.url()).searchParams.has('eventId'),
  );
  await monitor.getByRole('button', { name: '应用筛选', exact: true }).click();
  const actual = await (await snapshot).json();
  expect(actual.totals).toEqual({
    totalStock: 3,
    availableStock: 3,
    confirmedOrders: 0,
    cancelledOrders: 2,
  });
  await expect(monitor.getByTestId('stat-confirmed')).toHaveText('0');
  await expect(monitor.getByTestId('stat-cancelled')).toHaveText('2');
  await expect(monitor.getByTestId('stat-available')).toHaveText('3');
  await expect(monitor.getByTestId('metric-new-orders')).toHaveText('2');
  await monitor.screenshot({
    path: test.info().outputPath('monitoring-after-cancellation.png'),
  });
  await page.setViewportSize({ width: 390, height: 844 });
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= innerWidth,
    ),
  ).toBe(true);
  const details = monitor.getByRole('region', {
    name: '票种统计明细',
    exact: true,
  });
  await expect(details).toBeVisible();
  expect(
    await details.evaluate(
      (element) => element.scrollWidth > element.clientWidth,
    ),
  ).toBe(true);
  await monitor.screenshot({
    path: test.info().outputPath('monitoring-mobile-with-orders.png'),
  });
});
