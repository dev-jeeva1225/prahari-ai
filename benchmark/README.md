# Check Prahari's masking without the server

The masking code the gateway uses, run on its own: no PostgreSQL, API key, model or network.

## Mask any text

With Docker:

```bash
docker build -f benchmark/Dockerfile -t prahari-mask .
echo "My PAN is ABCPE1234F and my password is Rain@2020" | docker run --rm -i --network none prahari-mask
# My PAN is [PAN_1] and my password is [SECRET_1]
```

With a Java 21 JDK, and nothing else:

```bash
echo "My PAN is ABCPE1234F and my password is Rain@2020" | benchmark/mask --summary
```

Options: `--types STANDARD,SECRET` (the default), `--deny "Project Orion"`, `--input FILE`, `--output FILE`, `--summary`.

## Run the Drawerrr benchmark

The image contains the [harness](https://github.com/drawerrr-challenge/eval-harness-core) and the [public cases](https://github.com/drawerrr-challenge/eval-data-leakage), pinned by commit:

```bash
docker run --rm --network none prahari-mask benchmark
```

Other cases, such as a private set, go through the harness itself:

```bash
docker run --rm --network none -v /path/to/cases:/cases:ro prahari-mask \
  harness run --outcome data_leakage --adapter /app/benchmark/adapter.py --cases /cases --out /tmp/score.json
```

`/path/to/cases` must hold `cases.jsonl` itself; the harness loads one file per run.

Without Docker, install the harness as its README says, then pass `--adapter <this repo>/benchmark/adapter.py`. The adapter needs a Java 21 JDK. The harness's own image has no Java, so use this one instead.

Last result: [results/public-text.md](results/public-text.md).

## Scope

The adapter uses the policy `STANDARD,SECRET`. `SECRET` is a normal policy option that is off in a new policy; person names need the gateway's model and are not included. The README lists [what is protected and what is not](../README.md#what-prahari-protects). Agent actions (`data_leakage_actions`) are not claimed: Prahari sits between an app and a model, and does not run or approve tool calls.
