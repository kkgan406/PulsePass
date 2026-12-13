import { expect, test } from '@playwright/test';
const password = process.env.E2E_PASSWORD;
if (!password) throw new Error('Use the isolated backend browser runner');

test('administrator workbench shows real mock diagnostics and evidence, then clears private state on logout', async ({
  page,
}) => {
  await page.goto('/');
  const panel = page.getByRole('region', { name: 'Agent 工作台', exact: true });
  await expect(panel).toHaveCount(0);
  await page.getByLabel('账号', { exact: true }).fill('demo-admin');
  await page.getByLabel('密码', { exact: true }).fill(password);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(panel).toBeVisible();
  await expect(panel.getByTestId('agent-evidence')).toHaveCount(0);
  await panel.getByLabel('运营问题', { exact: true }).fill('系统现在正常吗？');
  const response = page.waitForResponse(
    (r) =>
      new URL(r.url()).pathname === '/api/admin/agent/chat' &&
      r.request().method() === 'POST',
  );
  await panel.getByRole('button', { name: '提交问题', exact: true }).click();
  const http = await response;
  expect(http.status()).toBe(200);
  const data = await http.json();
  expect(data.modelMode).toBe('MOCK');
  expect(data.answerMode).toBe('DETERMINISTIC');
  expect(data.status).toBe('INCOMPLETE');
  expect(data.evidence).toHaveLength(1);
  expect(data.evidence[0].tool).toBe('get_operational_diagnostics');
  expect(data.evidence[0].data.health.database).toBe('UP');
  await expect(panel.getByLabel('Agent 回答', { exact: true })).toHaveText(
    data.answer,
  );
  expect(data.answer).toMatch(/^结论：本次采集时系统状态正常/);
  await expect(panel.getByLabel('Agent 回答', { exact: true })).toContainText(
    '服务和数据库访问均正常',
  );
  await expect(panel).toContainText('结果不完整');
  await expect(panel).toContainText('MOCK · 模拟模式，非在线模型');
  await expect(panel).toContainText(data.executionId);
  await expect(panel).toContainText(http.headers()['x-request-id']!);
  const evidence = panel.getByTestId('agent-evidence').locator('details');
  await evidence.locator('summary').click();
  await expect(evidence.locator('pre')).toBeVisible();
  expect(JSON.parse(await evidence.locator('pre').innerText())).toEqual(
    data.evidence[0].data,
  );
  await expect(evidence).toContainText('分项采集时间见结果');
  await panel.screenshot({ path: test.info().outputPath('agent-desktop.png') });
  await page.setViewportSize({ width: 390, height: 844 });
  await panel.scrollIntoViewIfNeeded();
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
  await panel.screenshot({ path: test.info().outputPath('agent-mobile.png') });
  await page.getByRole('button', { name: '退出登录', exact: true }).click();
  await expect(panel).toHaveCount(0);
  await expect(page.locator('body')).not.toContainText(data.executionId);
  await page.getByLabel('账号', { exact: true }).fill('demo-user-1');
  await page.getByLabel('密码', { exact: true }).fill(password);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(
    page.getByRole('button', { name: '退出登录', exact: true }),
  ).toBeVisible();
  await expect(panel).toHaveCount(0);
  const csrf = await (await page.request.get('/api/auth/csrf')).json();
  const denied = await page.request.post('/api/admin/agent/chat', {
    data: { question: '系统现在正常吗？' },
    headers: { [csrf.headerName]: csrf.token },
  });
  expect(denied.status()).toBe(403);
  expect((await denied.json()).code).toBe('FORBIDDEN');
});
