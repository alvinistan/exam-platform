import { useState } from 'react';
import { Link } from 'react-router';
import { useMutation } from '@tanstack/react-query';
import { Search } from 'lucide-react';
import { Alert, Badge, Button, Card, SelectField, TextField } from '@/components/ui';
import { ApiError } from '@/lib/api/problem';
import { curriculumName, useCurricula } from '@/features/admin/library/api';
import { kindLabel, searchMaterials, useGraph, type SearchHit } from './api';

const pages = (h: SearchHit) => (h.pageFrom === h.pageTo ? `p. ${h.pageFrom}` : `pp. ${h.pageFrom}–${h.pageTo}`);

/**
 * A test search over approved materials (AI extension Phase 5). It shows exactly the evidence question writing will
 * be given: which material, chapter and pages each piece came from, and how it was found.
 */
export function SearchPage() {
  const curricula = useCurricula();
  const [query, setQuery] = useState('');
  const [curriculumId, setCurriculumId] = useState('');
  const [nodeId, setNodeId] = useState('');
  const graph = useGraph(curriculumId);
  const focusable = (graph.data?.nodes ?? [])
    .filter((n) => n.status === 'APPROVED')
    .sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }));
  const [error, setError] = useState<string>();
  const run = useMutation({
    mutationFn: () => searchMaterials(query.trim(), curriculumId || null, nodeId || null),
    onError: (e) =>
      setError(e instanceof ApiError ? (e.problem?.errors?.[0]?.message ?? e.message) : 'The search didn’t work. Try again.'),
  });
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!query.trim()) {
      setError('Type what to look for.');
      return;
    }
    setError(undefined);
    run.mutate();
  };
  const result = run.data;
  return (
    <div className="flex flex-col gap-6">
      <div>
        <h1 className="text-2xl font-extrabold tracking-tight">Material search</h1>
        <p className="max-w-2xl text-muted">
          Try a search to see what evidence the AI would be given. Only approved materials are searched, and only their current
          file.
        </p>
      </div>
      <Card className="p-6">
        <form onSubmit={submit} className="flex flex-col gap-4 md:flex-row md:items-end" noValidate role="search">
          <div className="flex-1">
            <TextField
              label="Search for"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              error={error}
              maxLength={500}
            />
          </div>
          <div className="md:w-72">
            <SelectField
              label="Curriculum"
              value={curriculumId}
              onChange={(e) => {
                setCurriculumId(e.target.value);
                setNodeId('');
              }}
            >
              <option value="">All curricula</option>
              {curricula.data?.map((c) => (
                <option key={c.id} value={c.id}>
                  {curriculumName(c)}
                </option>
              ))}
            </SelectField>
          </div>
          {curriculumId && focusable.length > 0 && (
            <div className="md:w-64">
              <SelectField label="Focus on" value={nodeId} onChange={(e) => setNodeId(e.target.value)}>
                <option value="">Whole curriculum</option>
                {focusable.map((n) => (
                  <option key={n.id} value={n.id}>
                    {n.name} ({kindLabel(n.kind)})
                  </option>
                ))}
              </SelectField>
            </div>
          )}
          <Button type="submit" loading={run.isPending}>
            <Search aria-hidden="true" className="size-4" /> Search
          </Button>
        </form>
      </Card>

      {result && (
        <section aria-labelledby="results" className="flex flex-col gap-4">
          <div className="flex flex-wrap items-center gap-3">
            <h2 id="results" className="text-lg font-bold">
              {result.hits.length === 0
                ? 'Nothing found'
                : `${result.hits.length} ${result.hits.length === 1 ? 'piece' : 'pieces'} found`}
            </h2>
            <Badge tone={result.mode === 'HYBRID' ? 'primary' : 'neutral'}>
              {result.mode === 'HYBRID' ? 'Keywords and meaning' : 'Keywords only'}
            </Badge>
          </div>
          {result.notice && <Alert tone="info" title={result.notice} />}
          {result.hits.length === 0 && (
            <p className="text-ink-2">Try other words, or check that the material is approved and has been indexed.</p>
          )}
          <ol className="flex flex-col gap-3">
            {result.hits.map((h, i) => (
              <li key={h.chunkId}>
                <Card className="flex flex-col gap-2 p-5">
                  <div className="flex flex-wrap items-baseline justify-between gap-2">
                    <p className="font-semibold">
                      <span className="mr-2 text-muted tabular-nums">{i + 1}.</span>
                      <Link to={`/admin/library/${h.materialId}`}>{h.materialTitle}</Link>
                      <span className="font-normal text-ink-2">
                        {' '}
                        · {h.sectionTitle ?? 'No chapter'} · {pages(h)}
                      </span>
                    </p>
                    <p className="flex gap-1.5 text-[12.5px]">
                      {h.keywordRank !== null && <Badge>Keyword #{h.keywordRank}</Badge>}
                      {h.meaningRank !== null && <Badge tone="primary">Meaning #{h.meaningRank}</Badge>}
                      {h.graphRank !== null && <Badge tone="premium">Map #{h.graphRank}</Badge>}
                    </p>
                  </div>
                  <p className="text-[14.5px] whitespace-pre-line text-ink-2">{h.text}</p>
                </Card>
              </li>
            ))}
          </ol>
        </section>
      )}
    </div>
  );
}
