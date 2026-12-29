import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { clearSession } from '@/lib/auth/session';
import { jsonResponse, mockApi, renderRoute, signedIn } from '@/test/render';

afterEach(() => {
  vi.unstubAllGlobals();
  clearSession();
});

const row = { id: 'r1', name: 'Test name', about: '', body: 'Test review text.', rating: null, published: true, version: 3 };

describe('Admin → Student reviews', () => {
  it('saves a review only after the permission box is ticked', async () => {
    const sent: unknown[] = [];
    mockApi({
      ...signedIn({ roles: ['ADMIN', 'STUDENT'] }),
      'GET /api/admin/catalog/reviews': () => jsonResponse(sent.length ? [row] : []),
      'POST /api/admin/catalog/reviews': ({ body }) => {
        sent.push(body);
        return jsonResponse(row, 201);
      },
    });
    renderRoute('/admin/reviews');
    const user = userEvent.setup();
    expect(await screen.findByText('No reviews yet')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add a review' }));
    const dialog = screen.getByRole('dialog', { name: 'Add a review' });
    await user.type(within(dialog).getByLabelText(/^Name/), 'Test name');
    await user.type(within(dialog).getByLabelText(/^What they said/), 'Test review text.');
    expect(within(dialog).getByRole('button', { name: 'Save' })).toBeDisabled();
    await user.click(within(dialog).getByRole('checkbox', { name: /A real person wrote this/ }));
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Test review text.')).toBeInTheDocument();
    expect(sent).toEqual([{ name: 'Test name', about: '', body: 'Test review text.', rating: null, published: true, confirmed: true }]);
  });

  it('removes a review', async () => {
    let gone = false;
    mockApi({
      ...signedIn({ roles: ['ADMIN', 'STUDENT'] }),
      'GET /api/admin/catalog/reviews': () => jsonResponse(gone ? [] : [row]),
      'DELETE /api/admin/catalog/reviews/r1': () => {
        gone = true;
        return new Response(null, { status: 204 });
      },
    });
    renderRoute('/admin/reviews');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Edit the review by Test name' }));
    await user.click(screen.getByRole('button', { name: 'Remove' }));
    await waitFor(() => expect(screen.getByText('No reviews yet')).toBeInTheDocument());
  });
});
