import { expect, test, type Page } from '@playwright/test';
import process from 'node:process';

const password = process.env.E2E_PASSWORD;
if (!password) throw new Error('An isolated test password is required');

async function fillLogin(
  page: Page,
  username: string,
  secret = password as string,
) {
  await page.goto('/');
  await page.getByLabel('账号', { exact: true }).fill(username);
  await page.getByLabel('密码', { exact: true }).fill(secret);
}

test('user signs in, restores identity after reload, and signs out', async ({
  page,
  context,
}, info) => {
  await fillLogin(page, 'demo-user-1');
  await page.getByRole('button', { name: '登录', exact: true }).click();

  await expect(page.getByRole('heading', { name: '欢迎回来' })).toBeVisible();
  await expect(page.getByText('demo-user-1', { exact: true })).toBeVisible();
  await expect(page.getByText('普通用户', { exact: true })).toBeVisible();
  expect(
    (await context.cookies()).find((cookie) => cookie.name === 'SESSION'),
  ).toMatchObject({
    httpOnly: true,
    sameSite: 'Lax',
  });
  expect(
    await page.evaluate(() => [localStorage.length, sessionStorage.length]),
  ).toEqual([0, 0]);

  const identity = page.waitForResponse((response) =>
    response.url().endsWith('/api/auth/me'),
  );
  await page.reload();
  expect((await identity).status()).toBe(200);
  await expect(page.getByRole('heading', { name: '欢迎回来' })).toBeVisible();
  await page.screenshot({
    path: info.outputPath('signed-in.png'),
    fullPage: true,
  });

  await page.getByRole('button', { name: '退出登录', exact: true }).click();
  await expect(
    page.getByRole('button', { name: '登录', exact: true }),
  ).toBeVisible();
  expect((await page.request.get('/api/auth/me')).status()).toBe(401);
  await page.reload();
  await expect(page.getByLabel('账号', { exact: true })).toBeVisible();
});

test('incorrect credentials display a rejection and clear the password', async ({
  page,
}) => {
  await fillLogin(page, 'demo-user-1', 'incorrect-synthetic-password');
  await page.getByRole('button', { name: '登录', exact: true }).click();

  await expect(page.getByRole('alert')).toContainText('账号或密码错误');
  await expect(page.getByLabel('密码', { exact: true })).toHaveValue('');
  await expect(page.getByRole('heading', { name: '欢迎回来' })).toHaveCount(0);
  expect((await page.request.get('/api/auth/me')).status()).toBe(401);
});

test('administrator identity is displayed from the server response', async ({
  page,
}) => {
  await fillLogin(page, 'demo-admin');
  await page.getByRole('button', { name: '登录', exact: true }).click();

  await expect(page.getByRole('heading', { name: '欢迎回来' })).toBeVisible();
  await expect(page.getByText('管理员', { exact: true })).toBeVisible();
  expect(await (await page.request.get('/api/auth/me')).json()).toMatchObject({
    username: 'demo-admin',
    role: 'ADMIN',
  });
});

test('duplicate submit events create only one login request', async ({
  page,
}) => {
  let loginRequests = 0;
  page.on('request', (request) => {
    if (
      request.url().endsWith('/api/auth/login') &&
      request.method() === 'POST'
    )
      loginRequests++;
  });
  await fillLogin(page, 'demo-user-2');
  await page.locator('form').evaluate((form) => {
    form.dispatchEvent(
      new Event('submit', { bubbles: true, cancelable: true }),
    );
    form.dispatchEvent(
      new Event('submit', { bubbles: true, cancelable: true }),
    );
  });

  await expect(page.getByRole('heading', { name: '欢迎回来' })).toBeVisible();
  expect(loginRequests).toBe(1);
});

test('login remains usable on a narrow screen', async ({ page }, info) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await fillLogin(page, 'demo-user-1');
  await page.getByRole('button', { name: '登录', exact: true }).click();

  await expect(page.getByRole('button', { name: '退出登录' })).toBeVisible();
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= innerWidth,
    ),
  ).toBe(true);
  await page.screenshot({
    path: info.outputPath('mobile-signed-in.png'),
    fullPage: true,
  });
});
