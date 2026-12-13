import { expect, test } from '@playwright/test';

const password = process.env.E2E_PASSWORD;
if (!password) throw new Error('Use the isolated backend browser runner');

test('reported Beijing dates save a real draft and invalid ordering stays editable', async ({
  page,
}) => {
  await page.goto('/');
  await page.getByLabel('账号', { exact: true }).fill('demo-admin');
  await page.getByLabel('密码', { exact: true }).fill(password);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  const admin = page.getByRole('region', { name: '活动管理', exact: true });
  await expect(admin).toBeVisible();
  await expect(admin.getByLabel('售票开始', { exact: true })).toBeEnabled();
  const name = `时间复核-${Date.now()}`;
  await admin.getByLabel('活动名称', { exact: true }).fill(name);
  await admin.getByLabel('地点', { exact: true }).fill('隔离测试场地');
  await admin.getByLabel('售票开始', { exact: true }).fill('2026-12-13T10:35');
  await admin.getByLabel('售票结束', { exact: true }).fill('2026-12-13T10:35');
  await admin.getByLabel('活动开始', { exact: true }).fill('2026-12-14T10:35');
  const creates: string[] = [];
  page.on('request', (r) => {
    if (
      r.method() === 'POST' &&
      new URL(r.url()).pathname === '/api/admin/events'
    )
      creates.push(r.postData() ?? '');
  });
  await admin.getByRole('button', { name: '创建草稿', exact: true }).click();
  await expect(admin.getByRole('alert')).toContainText(
    '售票结束时间必须晚于售票开始时间',
  );
  expect(creates).toEqual([]);
  await expect(admin.getByLabel('售票结束', { exact: true })).toBeEnabled();
  await admin.getByLabel('售票结束', { exact: true }).fill('2026-12-13T10:36');
  const response = page.waitForResponse(
    (r) =>
      r.request().method() === 'POST' &&
      new URL(r.url()).pathname === '/api/admin/events',
  );
  await admin.getByRole('button', { name: '创建草稿', exact: true }).click();
  const created = await response;
  expect(created.status()).toBe(201);
  const event = await created.json();
  expect(creates).toHaveLength(1);
  expect(JSON.parse(creates[0]!)).toMatchObject({
    saleStartsAt: '2026-12-13T02:35:00.000Z',
    saleEndsAt: '2026-12-13T02:36:00.000Z',
    eventStartsAt: '2026-12-14T02:35:00.000Z',
  });
  await expect(admin.getByText('草稿已保存', { exact: true })).toBeVisible();
  const stored = await (
    await page.request.get(`/api/admin/events/${event.id}`)
  ).json();
  expect(stored).toMatchObject({
    name,
    status: 'DRAFT',
    saleStartsAt: '2026-12-13T02:35:00Z',
    saleEndsAt: '2026-12-13T02:36:00Z',
    eventStartsAt: '2026-12-14T02:35:00Z',
  });
  await admin.getByLabel('票种名称', { exact: true }).fill('复核票种');
  await admin.getByLabel('票价（分）', { exact: true }).fill('100');
  await admin.getByLabel('总库存', { exact: true }).fill('2');
  await admin.getByRole('button', { name: '添加票种', exact: true }).click();
  await expect(admin.getByText('票种已保存', { exact: true })).toBeVisible();
  await admin.getByLabel('活动开始', { exact: true }).fill('2026-12-14T10:40');
  await admin.getByRole('button', { name: '保存草稿', exact: true }).click();
  await expect(admin.getByText('草稿已保存', { exact: true })).toBeVisible();
  await admin.screenshot({
    path: test.info().outputPath('editable-draft.png'),
  });
});
