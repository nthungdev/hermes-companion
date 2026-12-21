const paths = {
 menu:'M3 8h18M3 15h12',
 more:'M5 12h.2M12 12h.2M19 12h.2',
 voice:'M3 10v4m4-8v12m5-16v20m5-15v10m4-7v4',
 send:'M12 20V4m-7 7 7-7 7 7',
 close:'M6 6l12 12M6 18 18 6',
 calendar:'M4 5h16v16H4zM8 3v4m8-4v4M4 10h16M8 14h2m4 0h2m-8 3h2',
 arrow:'M4 12h16m-6-6 6 6-6 6',
 down:'M6 9l6 6 6-6',
 check:'M4 12l5 5L20 6',
 plus:'M5 12h14M12 5v14',
 reset:'M4 4v6h6M4 10a8 8 0 1 1 1 7',
 spark:'M12 2Q13 11 22 12Q13 13 12 22Q11 13 2 12Q11 11 12 2Z'
}
const icon = name => `<svg aria-hidden="true" viewBox="0 0 24 24"><path d="${paths[name]}"/></svg>`
const button = (name,label) => `<button class="${name}" aria-label="${label}" title="${label}">${icon(name)}</button>`
